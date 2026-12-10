package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.TestcontainersConfiguration;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.SkillClassificationStatus;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.entity.KnowledgePointStatus;
import com.wengu.knowledge.entity.SkillSource;
import com.wengu.knowledge.entity.TopicSource;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.llm.service.LlmException;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.service.SkillService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.task.TaskExecutor;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 给知识点分技能和主题（#140、#157，决策 057、058）：取哪些、按规则归项目经历、分组、写回、出错时的状态。
 * 用真实的 MySQL；模型调用换成模拟的 {@link SkillClassifier}、{@link TopicClassifier}，线程池换成 {@link ManualTaskExecutor}。
 * 分主题默认把每个知识点都分到“没分主题”，只测分技能的测试不用管它。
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

    @Autowired
    private SkillService skillService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @MockitoBean
    private SkillClassifier classifier;

    @MockitoBean
    private TopicClassifier topicClassifier;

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
        topicsAll(TopicValue.NONE);
    }

    /** 模型把每个知识点都分到同一个主题 */
    private void topicsAll(String topic) {
        when(topicClassifier.classify(any(), anyList())).thenAnswer(inv -> {
            List<SkillClassifier.Candidate> candidates = inv.getArgument(1);
            return candidates.stream().collect(Collectors.toMap(SkillClassifier.Candidate::id, c -> topic));
        });
    }

    /** 直接改库里的技能和主题 */
    private void classified(KnowledgePoint kp, String skill, SkillSource skillSource, String topic,
                            TopicSource topicSource) {
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getSkillSlug, skill).set(KnowledgePoint::getSkillSource, skillSource)
                .set(KnowledgePoint::getTopicSlug, topic).set(KnowledgePoint::getTopicSource, topicSource)
                .eq(KnowledgePoint::getId, kp.getId()));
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
        assertThat(service.status(userId)).isEqualTo(new SkillClassificationStatus(0, false, null, 0));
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
                .isEqualTo(new SkillClassificationStatus(45, false, ErrorCode.LLM_AUTH_FAILED.getMessage(), 0));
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
                .isEqualTo(new SkillClassificationStatus(39, false, ErrorCode.LLM_INVALID_OUTPUT.getMessage(), 0));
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

        assertThat(service.start(userId)).isEqualTo(new SkillClassificationStatus(1, true, null, 0));
        executor.runAll();
    }

    @Test
    void 队列满时直接失败() {
        kp("题", KnowledgePointType.CONCEPT);
        ((ManualTaskExecutor) testExecutor).setFull(true);

        assertThat(service.start(userId))
                .isEqualTo(new SkillClassificationStatus(1, false, SkillClassificationService.QUEUE_FULL, 0));
        verify(classifier, never()).classify(anyList());
    }

    @Test
    void 测试配置里确认后不自动分() {
        kp("题", KnowledgePointType.CONCEPT);

        service.onKnowledgePointsCreated(userId);

        assertThat(service.status(userId).running()).isFalse();
    }

    // ---- 分主题（#157） ----

    @Test
    void 分完技能接着分主题_按技能分组_项目经历和其他不分() {
        KnowledgePoint aop = kp("Spring AOP 用的是哪种代理", KnowledgePointType.MECHANISM);
        KnowledgePoint mvcc = kp("MVCC 是什么", KnowledgePointType.CONCEPT);
        KnowledgePoint ioc = kp("Bean 的生命周期", KnowledgePointType.MECHANISM);
        KnowledgePoint vue = kp("Vue 的响应式", KnowledgePointType.CONCEPT);
        KnowledgePoint experience = kp("你在项目里怎么用缓存", KnowledgePointType.EXPERIENCE);
        when(classifier.classify(anyList())).thenReturn(
                Map.of(aop.getId(), "spring", mvcc.getId(), "mysql", ioc.getId(), "spring", vue.getId(), "other"));
        when(topicClassifier.classify(argThat(s -> s != null && s.slug().equals("spring")), anyList()))
                .thenReturn(Map.of(aop.getId(), "spring.aop", ioc.getId(), "spring.ioc"));

        service.run(userId);

        ArgumentCaptor<Skill> skills = ArgumentCaptor.captor();
        ArgumentCaptor<List<SkillClassifier.Candidate>> sent = ArgumentCaptor.captor();
        verify(topicClassifier, times(2)).classify(skills.capture(), sent.capture());
        // 按学习顺序：先遇到 spring
        assertThat(skills.getAllValues()).extracting(Skill::slug).containsExactly("spring", "mysql");
        assertThat(sent.getAllValues().getFirst()).extracting(SkillClassifier.Candidate::id)
                .containsExactly(aop.getId(), ioc.getId());
        assertThat(List.of(reload(aop), reload(ioc), reload(mvcc), reload(vue), reload(experience)))
                .extracting(KnowledgePoint::getTopicSlug, KnowledgePoint::getTopicSource)
                .containsExactly(tuple("spring.aop", TopicSource.AI), tuple("spring.ioc", TopicSource.AI),
                        tuple(null, TopicSource.AI), tuple(null, null), tuple(null, null));
        assertThat(service.status(userId)).isEqualTo(new SkillClassificationStatus(0, false, null, 0));
    }

    @Test
    void 已经分好技能的只分主题_用户改过的主题不动() {
        KnowledgePoint pending = kp("Redis 为什么快", KnowledgePointType.MECHANISM);
        classified(pending, "redis", SkillSource.AI, null, null);
        KnowledgePoint mine = kp("跳表", KnowledgePointType.MECHANISM);
        classified(mine, "redis", SkillSource.AI, "redis.overview", TopicSource.USER);
        // 以后图谱里去掉了的技能没有主题，不分
        KnowledgePoint removed = kp("某个去掉的技能", KnowledgePointType.CONCEPT);
        classified(removed, "removed-skill", SkillSource.AI, null, null);
        assertThat(service.status(userId)).isEqualTo(new SkillClassificationStatus(0, false, null, 1));

        service.run(userId);

        verify(classifier, never()).classify(anyList());
        ArgumentCaptor<List<SkillClassifier.Candidate>> sent = ArgumentCaptor.captor();
        verify(topicClassifier).classify(any(), sent.capture());
        assertThat(sent.getValue()).extracting(SkillClassifier.Candidate::id).containsExactly(pending.getId());
        assertThat(reload(mine).getTopicSlug()).isEqualTo("redis.overview");
        assertThat(reload(removed).getTopicSource()).isNull();
    }

    @Test
    void 分主题的过程中用户改了技能的不写() {
        KnowledgePoint kp = kp("@Transactional 失效", KnowledgePointType.TROUBLESHOOTING);
        classified(kp, "spring", SkillSource.AI, null, null);
        when(topicClassifier.classify(any(), anyList())).thenAnswer(inv -> {
            // 模型还在想的时候，用户把技能改成了 MySQL，主题清空
            classified(kp, "mysql", SkillSource.USER, null, null);
            return Map.of(kp.getId(), "spring.transaction");
        });

        service.run(userId);

        assertThat(reload(kp).getSkillSlug()).isEqualTo("mysql");
        assertThat(reload(kp).getTopicSource()).isNull();
    }

    @Test
    void 分主题时模型出错_停下记下原因() {
        KnowledgePoint jvm = kp("GC Roots", KnowledgePointType.CONCEPT);
        KnowledgePoint redis = kp("Redis 持久化", KnowledgePointType.MECHANISM);
        when(classifier.classify(anyList())).thenReturn(Map.of(jvm.getId(), "jvm", redis.getId(), "redis"));
        when(topicClassifier.classify(any(), anyList())).thenThrow(new LlmException(ErrorCode.LLM_TIMEOUT));

        service.run(userId);

        verify(topicClassifier, times(1)).classify(any(), anyList());
        assertThat(service.status(userId))
                .isEqualTo(new SkillClassificationStatus(0, false, ErrorCode.LLM_TIMEOUT.getMessage(), 2));
    }

    @Test
    void 分主题漏了的留着_记下原因() {
        KnowledgePoint a = kp("类加载过程", KnowledgePointType.MECHANISM);
        KnowledgePoint b = kp("双亲委派", KnowledgePointType.MECHANISM);
        classifyAllAs("jvm");
        when(topicClassifier.classify(any(), anyList())).thenReturn(Map.of(a.getId(), "jvm.class-loading"));

        service.run(userId);

        assertThat(reload(a).getTopicSlug()).isEqualTo("jvm.class-loading");
        assertThat(reload(b).getTopicSource()).isNull();
        assertThat(service.status(userId))
                .isEqualTo(new SkillClassificationStatus(0, false, ErrorCode.LLM_INVALID_OUTPUT.getMessage(), 1));
    }

    @Test
    void 自动开始时等事务提交以后再开始() {
        kp("题", KnowledgePointType.CONCEPT);
        ManualTaskExecutor executor = new ManualTaskExecutor();
        SkillClassificationService autoStarting = new SkillClassificationService(knowledgePointMapper, classifier,
                topicClassifier, skillService, executor, true);

        transactionTemplate.executeWithoutResult(tx -> {
            autoStarting.onSkillChanged(userId);
            assertThat(autoStarting.status(userId).running()).isFalse();
        });

        assertThat(autoStarting.status(userId).running()).isTrue();
        // 不在事务里调用时直接开始
        long other = NEXT_USER.getAndIncrement();
        autoStarting.onKnowledgePointsCreated(other);
        assertThat(autoStarting.status(other).running()).isTrue();
    }
}
