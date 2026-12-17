package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.TestcontainersConfiguration;
import com.wengu.common.exception.BusinessException;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.ConfirmUpdatesRequest;
import com.wengu.knowledge.dto.ConfirmUpdatesRequest.Item;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.TemplateUpdate;
import com.wengu.knowledge.dto.UpdateDecision;
import com.wengu.knowledge.dto.UpdateKnowledgePointRequest;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.entity.KpRevision;
import com.wengu.knowledge.entity.SkillSource;
import com.wengu.knowledge.entity.TopicSource;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.knowledge.mapper.KpRevisionMapper;
import com.wengu.review.fsrs.Rating;
import com.wengu.review.service.ReviewService;
import com.wengu.skill.dto.Template;
import com.wengu.skill.service.SkillService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.doReturn;

/**
 * 官方题有更新（#189，决策 064）：哪些提示、默认怎么处理、换成官方的和保持自己的各改了什么、过时时拒绝。
 * 官方题用仓库里的，再用 spy 换成“改到第几版”的样子。每个测试用一个新的用户 id。
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TemplateUpdateServiceTest {

    private static final AtomicLong NEXT_USER = new AtomicLong(System.nanoTime() % 1_000_000 + 5_000_000);

    private static final String SLUG = "redis.why-fast";

    @Autowired
    private TemplateUpdateService service;

    @Autowired
    private KnowledgePointService knowledgePointService;

    @Autowired
    private ReviewService reviewService;

    @MockitoSpyBean
    private SkillService skillService;

    @Autowired
    private KnowledgePointMapper knowledgePointMapper;

    @Autowired
    private KpRevisionMapper revisionMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private long userId;
    /** 官方题的第 1 版，用户加入时的样子 */
    private Template first;

    @BeforeEach
    void setUp() {
        userId = NEXT_USER.getAndIncrement();
        jdbc.update("INSERT INTO user_settings (user_id, daily_new_limit, timezone, day_start_hour)"
                + " VALUES (?, 3, 'Asia/Shanghai', 4)", userId);
        first = skillService.findTemplate(SLUG).orElseThrow();
    }

    /** 官方题改到第 version 版 */
    private Template officialChanged(int version) {
        Template changed = new Template(first.skill(), SLUG, version, first.status(), first.depth(),
                "redis.data-types", "COMPARISON", "新标题 " + version, "新要点 " + version, first.sources(),
                Arrays.asList("第 2 版改了什么", "第 3 版改了什么").subList(0, version - 1));
        doReturn(Optional.of(changed)).when(skillService).findTemplate(SLUG);
        return changed;
    }

    /**
     * 加入第 1 版官方题之后的样子。
     *
     * @param draftItemId 不为 null 表示关联的是用户从草稿来的题
     */
    private long adopted(Long draftItemId) {
        long id = knowledgePointService.create(userId, null, List.of(new KnowledgePointService.NewKnowledgePoint(
                KnowledgePointType.valueOf(first.type()), first.title(), first.summary(), draftItemId))).getFirst();
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getTemplateSlug, SLUG).set(KnowledgePoint::getTemplateVersion, 1)
                .set(KnowledgePoint::getSkillSlug, first.skill()).set(KnowledgePoint::getSkillSource, SkillSource.TEMPLATE)
                .set(KnowledgePoint::getTopicSlug, first.topic()).set(KnowledgePoint::getTopicSource, TopicSource.TEMPLATE)
                .eq(KnowledgePoint::getId, id));
        return id;
    }

    private void edit(long id) {
        knowledgePointService.update(userId, id, new UpdateKnowledgePointRequest(null, null, "我改过的要点"));
    }

    private KnowledgePoint load(long id) {
        return knowledgePointMapper.selectById(id);
    }

    private List<KpRevision> revisions(long id) {
        return revisionMapper.selectList(new LambdaQueryWrapper<KpRevision>().eq(KpRevision::getKpId, id));
    }

    private List<TemplateUpdate> confirm(long id, int version, UpdateDecision decision) {
        return service.confirm(userId, new ConfirmUpdatesRequest(List.of(new Item(id, version, decision))));
    }

    private static void assertError(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    @Test
    void 版本落后的才提示_带上之后每一版改了什么() {
        long id = adopted(null);
        assertThat(service.pending(userId)).isEmpty();

        Template third = officialChanged(3);

        assertThat(service.pending(userId)).singleElement().isEqualTo(new TemplateUpdate(id, first.title(),
                KnowledgePointType.valueOf(first.type()), first.summary(), third,
                List.of("第 2 版改了什么", "第 3 版改了什么"), UpdateDecision.REPLACE));
        // 别的用户、删除了的不提示
        assertThat(service.pending(userId + 1_000_000)).isEmpty();
        knowledgePointService.delete(userId, List.of(id));
        assertThat(service.pending(userId)).isEmpty();
    }

    @Test
    void 官方题撤下了不提示() {
        adopted(null);
        doReturn(Optional.empty()).when(skillService).findTemplate(SLUG);

        assertThat(service.pending(userId)).isEmpty();
    }

    @Test
    void 改过的和关联到自己题的_默认保持自己的() {
        long edited = adopted(null);
        edit(edited);
        long linked = adopted(987654321L);
        officialChanged(2);

        assertThat(service.pending(userId)).extracting(TemplateUpdate::kpId, TemplateUpdate::suggested)
                .containsExactly(tuple(edited, UpdateDecision.KEEP),
                        tuple(linked, UpdateDecision.KEEP));
    }

    @Test
    void 没改过的换成官方的_进度不动_下次更新仍然默认换() {
        long id = adopted(null);
        reviewService.rate(userId, id, null, Rating.GOOD, null);
        var progress = reviewService.progressOf(userId, List.of(id)).get(id);
        officialChanged(2);

        assertThat(confirm(id, 2, UpdateDecision.REPLACE)).isEmpty();

        KnowledgePoint kp = load(id);
        assertThat(kp.getTitle()).isEqualTo("新标题 2");
        assertThat(kp.getType()).isEqualTo(KnowledgePointType.COMPARISON);
        assertThat(kp.getSummary()).isEqualTo("新要点 2");
        assertThat(kp.getTopicSlug()).isEqualTo("redis.data-types");
        assertThat(kp.getTemplateVersion()).isEqualTo(2);
        assertThat(reviewService.progressOf(userId, List.of(id)).get(id)).isEqualTo(progress);
        // 盖掉的是官方的旧内容，不存快照，所以以后仍然算没改过
        assertThat(revisions(id)).isEmpty();
        officialChanged(3);
        assertThat(service.pending(userId)).singleElement().satisfies(update -> {
            assertThat(update.changes()).containsExactly("第 3 版改了什么");
            assertThat(update.suggested()).isEqualTo(UpdateDecision.REPLACE);
        });
    }

    @Test
    void 改过的换成官方的_先存快照_自己选的主题不动() {
        long id = adopted(null);
        knowledgePointService.update(userId, id,
                new UpdateKnowledgePointRequest(null, null, "我改过的要点", null, "redis.persistence"));
        officialChanged(2);

        confirm(id, 2, UpdateDecision.REPLACE);

        assertThat(load(id).getSummary()).isEqualTo("新要点 2");
        assertThat(load(id).getTopicSlug()).isEqualTo("redis.persistence");
        assertThat(revisions(id)).extracting(KpRevision::getSummary).contains("我改过的要点").hasSize(2);
    }

    @Test
    void 保持自己的_内容不变_官方再改才又提示() {
        long id = adopted(null);
        edit(id);
        officialChanged(2);

        assertThat(confirm(id, 2, UpdateDecision.KEEP)).isEmpty();

        assertThat(load(id).getSummary()).isEqualTo("我改过的要点");
        assertThat(load(id).getTemplateVersion()).isEqualTo(2);
        assertThat(revisions(id)).hasSize(1);
        officialChanged(3);
        assertThat(service.pending(userId)).singleElement()
                .satisfies(update -> assertThat(update.changes()).containsExactly("第 3 版改了什么"));
    }

    @Test
    void 有一道过时了就都不执行() {
        long id = adopted(null);
        long other = adopted(null);
        officialChanged(3);

        // 页面上看到的是第 2 版，确认时已经到第 3 版
        assertError(() -> service.confirm(userId, new ConfirmUpdatesRequest(List.of(
                new Item(id, 3, UpdateDecision.REPLACE), new Item(other, 2, UpdateDecision.REPLACE)))), ErrorCode.CONFLICT);
        assertThat(load(id).getTemplateVersion()).isEqualTo(1);
        assertThat(load(id).getTitle()).isEqualTo(first.title());

        confirm(id, 3, UpdateDecision.KEEP);
        // 处理过了、别人的、删掉的
        assertError(() -> confirm(id, 3, UpdateDecision.REPLACE), ErrorCode.CONFLICT);
        assertError(() -> service.confirm(userId + 1_000_000, new ConfirmUpdatesRequest(List.of(
                new Item(other, 3, UpdateDecision.REPLACE)))), ErrorCode.CONFLICT);
        knowledgePointService.delete(userId, List.of(other));
        assertError(() -> confirm(other, 3, UpdateDecision.REPLACE), ErrorCode.CONFLICT);
    }

    @Test
    void 参数不合理() {
        long id = adopted(null);
        officialChanged(2);

        assertError(() -> service.confirm(userId, null), ErrorCode.BAD_REQUEST);
        assertError(() -> service.confirm(userId, new ConfirmUpdatesRequest(List.of())), ErrorCode.BAD_REQUEST);
        assertError(() -> confirm(id, 2, null), ErrorCode.BAD_REQUEST);
        assertError(() -> service.confirm(userId, new ConfirmUpdatesRequest(List.of(
                new Item(id, 2, UpdateDecision.KEEP), new Item(id, 2, UpdateDecision.REPLACE)))), ErrorCode.BAD_REQUEST);
    }
}
