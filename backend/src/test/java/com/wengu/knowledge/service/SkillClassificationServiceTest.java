package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.TestcontainersConfiguration;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.SkillClassificationStatus;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.entity.KnowledgePointStatus;
import com.wengu.knowledge.entity.SkillSource;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.llm.service.LlmException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.task.TaskExecutor;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 给知识点分技能（#140，决策 057）：取哪些、按规则归项目经历、分组、写回、出错时的状态。
 * 用真实的 MySQL；模型调用换成模拟的 {@link SkillClassifier}，线程池换成 {@link ManualTaskExecutor}。
 * <p>
 * 运行状态在 Service 的内存里、跨测试保留，所以每个测试用一个新的用户 id。
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class SkillClassificationServiceTest {

    private static final AtomicLong NEXT_USER = new AtomicLong(System.nanoTime() % 1_000_000 + 10_000);

    @Autowired
    private SkillClassificationService service;

    @Autowired
    private KnowledgePointMapper knowledgePointMapper;

    @MockitoBean
    private SkillClassifier classifier;

    @TestBean(name = "skillClassificationExecutor")
    private TaskExecutor testExecutor;

    static TaskExecutor testExecutor() {
        return new ManualTaskExecutor();
    }

    private long userId;
    private int sortOrder;

    @BeforeEach
    void setUp() {
        ((ManualTaskExecutor) testExecutor).reset();
        userId = NEXT_USER.getAndIncrement();
        sortOrder = 0;
    }

    private KnowledgePoint kp(String title, KnowledgePointType type) {
        KnowledgePoint kp = new KnowledgePoint();
        kp.setUserId(userId);
        kp.setType(type);
        kp.setTitle(title);
        kp.setSummary(title + " 的要点");
        kp.setStatus(KnowledgePointStatus.ACTIVE);
        kp.setSortOrder(++sortOrder);
        kp.setCreatedAt(Instant.now());
        kp.setUpdatedAt(Instant.now());
        knowledgePointMapper.insert(kp);
        return kp;
    }

    private KnowledgePoint reload(KnowledgePoint kp) {
        return knowledgePointMapper.selectById(kp.getId());
    }

    /** 模型把每个知识点都分到同一个技能 */
    private void classifyAllAs(String skill) {
        when(classifier.classify(anyList())).thenAnswer(inv -> {
            List<SkillClassifier.Candidate> candidates = inv.getArgument(0);
            return candidates.stream().collect(Collectors.toMap(SkillClassifier.Candidate::id, c -> skill));
        });
    }

    @Test
    void 个人经历按规则归项目经历_其余交给模型() {
        KnowledgePoint spring = kp("Spring 的三级缓存", KnowledgePointType.MECHANISM);
        KnowledgePoint experience = kp("你在项目里怎么用缓存", KnowledgePointType.EXPERIENCE);
        KnowledgePoint vue = kp("Vue 的响应式", KnowledgePointType.CONCEPT);
        when(classifier.classify(anyList())).thenReturn(Map.of(spring.getId(), "spring", vue.getId(), "other"));

        service.run(userId);

        assertThat(List.of(reload(spring), reload(experience), reload(vue)))
                .extracting(KnowledgePoint::getSkillSlug, KnowledgePoint::getSkillSource)
                .containsExactly(tuple("spring", SkillSource.AI), tuple("project", SkillSource.RULE),
                        tuple(null, SkillSource.AI));
        ArgumentCaptor<List<SkillClassifier.Candidate>> sent = ArgumentCaptor.captor();
        verify(classifier).classify(sent.capture());
        assertThat(sent.getValue()).extracting(SkillClassifier.Candidate::id)
                .containsExactly(spring.getId(), vue.getId());
        assertThat(service.status(userId)).isEqualTo(new SkillClassificationStatus(0, false, null));
    }

    @Test
    void 只分还没分的_删除的和分过的不动() {
        KnowledgePoint pending = kp("待分", KnowledgePointType.CONCEPT);
        KnowledgePoint deleted = kp("删掉的", KnowledgePointType.CONCEPT);
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getDeletedAt, Instant.now()).eq(KnowledgePoint::getId, deleted.getId()));
        KnowledgePoint mine = kp("用户改过的", KnowledgePointType.CONCEPT);
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getSkillSlug, "jvm").set(KnowledgePoint::getSkillSource, SkillSource.USER)
                .eq(KnowledgePoint::getId, mine.getId()));
        classifyAllAs("redis");

        assertThat(service.status(userId).unclassified()).isEqualTo(1);
        service.run(userId);

        assertThat(reload(pending).getSkillSlug()).isEqualTo("redis");
        assertThat(reload(deleted).getSkillSource()).isNull();
        assertThat(reload(mine).getSkillSlug()).isEqualTo("jvm");
        assertThat(reload(mine).getSkillSource()).isEqualTo(SkillSource.USER);
    }

    @Test
    void 每四十个一组() {
        IntStream.rangeClosed(1, 45).forEach(i -> kp("题 " + i, KnowledgePointType.CONCEPT));
        classifyAllAs("mysql");

        service.run(userId);

        ArgumentCaptor<List<SkillClassifier.Candidate>> sent = ArgumentCaptor.captor();
        verify(classifier, times(2)).classify(sent.capture());
        assertThat(sent.getAllValues()).extracting(List::size).containsExactly(40, 5);
        assertThat(sent.getAllValues().getFirst().getFirst().title()).isEqualTo("题 1");
        assertThat(service.status(userId).unclassified()).isZero();
    }

    @Test
    void 分的过程中用户改了的不覆盖() {
        KnowledgePoint kp = kp("MVCC", KnowledgePointType.MECHANISM);
        when(classifier.classify(anyList())).thenAnswer(inv -> {
            // 模型还在想的时候，用户在知识库里改成了 MySQL
            knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                    .set(KnowledgePoint::getSkillSlug, "mysql").set(KnowledgePoint::getSkillSource, SkillSource.USER)
                    .eq(KnowledgePoint::getId, kp.getId()));
            return Map.of(kp.getId(), "os");
        });

        service.run(userId);

        assertThat(reload(kp).getSkillSlug()).isEqualTo("mysql");
        assertThat(reload(kp).getSkillSource()).isEqualTo(SkillSource.USER);
    }

    @Test
    void 模型调用出错时停下_记下原因() {
        IntStream.rangeClosed(1, 45).forEach(i -> kp("题 " + i, KnowledgePointType.CONCEPT));
        when(classifier.classify(anyList())).thenThrow(new LlmException(ErrorCode.LLM_AUTH_FAILED));

        service.run(userId);

        verify(classifier, times(1)).classify(anyList());
        assertThat(service.status(userId))
                .isEqualTo(new SkillClassificationStatus(45, false, ErrorCode.LLM_AUTH_FAILED.getMessage()));
    }

    @Test
    void 漏了的留着_接着分下一组_最后记下原因() {
        List<KnowledgePoint> kps = IntStream.rangeClosed(1, 45).mapToObj(i -> kp("题 " + i, KnowledgePointType.CONCEPT))
                .toList();
        when(classifier.classify(anyList()))
                .thenReturn(Map.of(kps.get(0).getId(), "jvm"))
                .thenAnswer(inv -> {
                    List<SkillClassifier.Candidate> candidates = inv.getArgument(0);
                    return candidates.stream().collect(Collectors.toMap(SkillClassifier.Candidate::id, c -> "jvm"));
                });

        service.run(userId);

        assertThat(service.status(userId))
                .isEqualTo(new SkillClassificationStatus(39, false, ErrorCode.LLM_INVALID_OUTPUT.getMessage()));
    }

    @Test
    void 开始后在后台分_在分时不重复提交_再开始会清掉上次的错误() {
        kp("题", KnowledgePointType.CONCEPT);
        when(classifier.classify(anyList())).thenThrow(new LlmException(ErrorCode.LLM_TIMEOUT));
        ManualTaskExecutor executor = (ManualTaskExecutor) testExecutor;

        SkillClassificationStatus started = service.start(userId);
        assertThat(started.running()).isTrue();
        assertThat(service.start(userId).running()).isTrue();
        executor.runAll();
        verify(classifier, times(1)).classify(anyList());
        assertThat(service.status(userId).error()).isEqualTo(ErrorCode.LLM_TIMEOUT.getMessage());

        assertThat(service.start(userId)).isEqualTo(new SkillClassificationStatus(1, true, null));
        executor.runAll();
    }

    @Test
    void 队列满时直接失败() {
        kp("题", KnowledgePointType.CONCEPT);
        ((ManualTaskExecutor) testExecutor).setFull(true);

        assertThat(service.start(userId))
                .isEqualTo(new SkillClassificationStatus(1, false, SkillClassificationService.QUEUE_FULL));
        verify(classifier, never()).classify(anyList());
    }

    @Test
    void 测试配置里确认后不自动分() {
        kp("题", KnowledgePointType.CONCEPT);

        service.onKnowledgePointsCreated(userId);

        assertThat(service.status(userId).running()).isFalse();
    }
}
