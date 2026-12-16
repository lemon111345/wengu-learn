package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.TestcontainersConfiguration;
import com.wengu.common.exception.BusinessException;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.AdoptionItem;
import com.wengu.knowledge.dto.ConfirmAdoptionRequest;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.TemplateAdoptionView;
import com.wengu.knowledge.entity.AdoptionDecision;
import com.wengu.knowledge.entity.AdoptionStatus;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.entity.SkillSource;
import com.wengu.knowledge.entity.TemplateAdoption;
import com.wengu.knowledge.entity.TopicSource;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.knowledge.mapper.TemplateAdoptionMapper;
import com.wengu.llm.service.LlmException;
import com.wengu.review.service.ReviewService;
import com.wengu.skill.dto.Template;
import com.wengu.skill.dto.Tier;
import com.wengu.skill.service.SkillService;
import com.wengu.user.service.UserSettingsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.task.TaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 加入官方题（#144，决策 061）：取哪些题、判断结果怎么存、确认后写了什么、过时时拒绝。
 * 真实 MySQL，官方题用仓库里的 Redis 那一份（打开草稿开关）；模型换成模拟的 {@link TemplateMatcher}，
 * 线程池换成 {@link ManualTaskExecutor}。每个测试用一个新的用户 id。
 */
@SpringBootTest(properties = "wengu.content.show-drafts=true")
@Import(TestcontainersConfiguration.class)
class TemplateAdoptionServiceTest {

    private static final AtomicLong NEXT_USER = new AtomicLong(System.nanoTime() % 1_000_000 + 2_000_000);

    private static final String SKILL = "redis";

    @Autowired
    private TemplateAdoptionService service;

    @Autowired
    private TemplateAdoptionRecovery recovery;

    @Autowired
    private KnowledgePointService knowledgePointService;

    @Autowired
    private KnowledgeLibraryService libraryService;

    @Autowired
    private SkillProgressService skillProgressService;

    @Autowired
    private ReviewService reviewService;

    @Autowired
    private UserSettingsService settingsService;

    @Autowired
    private SkillService skillService;

    @Autowired
    private KnowledgePointMapper knowledgePointMapper;

    @Autowired
    private TemplateAdoptionMapper adoptionMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private TemplateMatcher matcher;

    @TestBean(name = "templateAdoptionExecutor")
    private TaskExecutor testExecutor;

    static TaskExecutor testExecutor() {
        return new ManualTaskExecutor();
    }

    private long userId;
    /** Redis 的核心题，按文件里的顺序 */
    private List<String> core;

    @BeforeEach
    void setUp() {
        executor().reset();
        userId = NEXT_USER.getAndIncrement();
        jdbc.update("INSERT INTO user_settings (user_id, daily_new_limit, timezone, day_start_hour)"
                + " VALUES (?, 3, 'Asia/Shanghai', 4)", userId);
        core = skillService.templates(SKILL).stream().filter(t -> t.depth().core()).map(Template::slug).toList();
        matches(Map.of());
    }

    private ManualTaskExecutor executor() {
        return (ManualTaskExecutor) testExecutor;
    }

    /** 这些官方题和知识点是同一道，缺一条要点 */
    private void matches(Map<String, Long> kpByTemplate) {
        Map<String, TemplateMatcher.Closest> closest = new HashMap<>();
        kpByTemplate.forEach((slug, kpId) -> closest.put(slug, new TemplateMatcher.Closest(kpId, List.of("缺的一条"), true)));
        closest(closest);
    }

    private void closest(Map<String, TemplateMatcher.Closest> closest) {
        when(matcher.match(any(), anyList(), anyList()))
                .thenReturn(new TemplateMatcher.Result(closest, "test-model", 100, 50));
    }

    private long kp(String title, KnowledgePointType type, String skill) {
        long id = knowledgePointService.create(userId, null,
                List.of(new KnowledgePointService.NewKnowledgePoint(type, title, title + " 的要点", null))).getFirst();
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getSkillSlug, skill).set(KnowledgePoint::getSkillSource, SkillSource.AI)
                .set(KnowledgePoint::getTopicSlug, skill + ".overview").set(KnowledgePoint::getTopicSource, TopicSource.USER)
                .eq(KnowledgePoint::getId, id));
        return id;
    }

    private long redisKp(String title) {
        return kp(title, KnowledgePointType.CONCEPT, SKILL);
    }

    private KnowledgePoint load(long id) {
        return knowledgePointMapper.selectById(id);
    }

    /** 发起并判断完 */
    private TemplateAdoptionView judged(String skill) {
        long id = service.start(userId, skill).id();
        executor().runAll();
        return service.get(userId, id);
    }

    private TemplateAdoptionView confirm(TemplateAdoptionView adoption) {
        return service.confirm(userId, adoption.id(), null);
    }

    /** 没删除的知识点，按学习顺序 */
    private List<KnowledgePoint> all() {
        return knowledgePointMapper.selectList(new LambdaQueryWrapper<KnowledgePoint>()
                .eq(KnowledgePoint::getUserId, userId).isNull(KnowledgePoint::getDeletedAt)
                .orderByAsc(KnowledgePoint::getSortOrder).orderByAsc(KnowledgePoint::getId));
    }

    private static List<String> slugs(List<AdoptionItem> items) {
        return items.stream().map(item -> item.template().slug()).toList();
    }

    private static void assertError(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    // ---- 判断 ----

    @Test
    void 判断完分成已经有了和新加入两组_确认前不动知识点() {
        long mine = redisKp("RDB 和 AOF 的区别");
        matches(Map.of("redis.rdb-vs-aof", mine));

        TemplateAdoptionView started = service.start(userId, SKILL);
        assertThat(started.status()).isEqualTo(AdoptionStatus.RUNNING);
        assertThat(started.matched()).isEmpty();
        assertThat(started.added()).isEmpty();

        executor().runAll();
        TemplateAdoptionView view = service.get(userId, started.id());

        assertThat(view.status()).isEqualTo(AdoptionStatus.READY);
        assertThat(view.matched()).singleElement().satisfies(item -> {
            assertThat(item.template().slug()).isEqualTo("redis.rdb-vs-aof");
            assertThat(item.existing()).isEqualTo(
                    new AdoptionItem.Existing(mine, "RDB 和 AOF 的区别", "RDB 和 AOF 的区别 的要点"));
            assertThat(item.missing()).containsExactly("缺的一条");
            assertThat(item.decision()).isNull();
        });
        assertThat(slugs(view.added())).isEqualTo(core.stream().filter(s -> !s.equals("redis.rdb-vs-aof")).toList());
        assertThat(all()).hasSize(1);
        TemplateAdoption row = adoptionMapper.selectById(view.id());
        assertThat(row.getModel()).isEqualTo("test-model");
        assertThat(row.getPromptVersion()).isEqualTo(TemplateMatcher.PROMPT_VERSION);
        assertThat(row.getPromptTokens()).isEqualTo(100);
    }

    @Test
    void 只给模型看同一技能下能关联的题() {
        long normal = redisKp("缓存雪崩");
        long suspended = redisKp("哨兵");
        knowledgePointService.suspend(userId, List.of(suspended));
        long deleted = redisKp("删掉的");
        knowledgePointService.delete(userId, List.of(deleted));
        kp("你在项目中是怎么使用缓存的？", KnowledgePointType.EXPERIENCE, SKILL);
        kp("B+ 树", KnowledgePointType.CONCEPT, "mysql");

        judged(SKILL);

        ArgumentCaptor<List<Template>> templates = ArgumentCaptor.captor();
        ArgumentCaptor<List<TemplateMatcher.Existing>> existing = ArgumentCaptor.captor();
        verify(matcher).match(any(), templates.capture(), existing.capture());
        assertThat(templates.getValue()).extracting(Template::slug).isEqualTo(core);
        assertThat(existing.getValue()).extracting(TemplateMatcher.Existing::id).containsExactly(normal, suspended);
    }

    @Test
    void 技能下一道题都没有时不调用模型() {
        TemplateAdoptionView view = judged(SKILL);

        assertThat(view.status()).isEqualTo(AdoptionStatus.READY);
        assertThat(slugs(view.added())).isEqualTo(core);
        assertThat(adoptionMapper.selectById(view.id()).getModel()).isNull();
        verify(matcher, never()).match(any(), anyList(), anyList());
    }

    @Test
    void 必会清单不包括不考虑的技能() {
        assertThat(slugs(judged(null).added())).containsAll(core);

        settingsService.ignoreSkill(userId, SKILL);

        // 目前只有 Redis 有官方题，以后别的必会技能有了，这里就不再是 CONFLICT
        List<String> others = skillService.graph().skills().stream()
                .filter(s -> s.tier() == Tier.REQUIRED && !s.slug().equals(SKILL))
                .flatMap(s -> skillService.templates(s.slug()).stream())
                .filter(t -> t.depth().core()).map(Template::slug).toList();
        if (others.isEmpty()) {
            assertError(() -> service.start(userId, null), ErrorCode.CONFLICT);
        } else {
            assertThat(slugs(judged(null).added())).isEqualTo(others);
        }
        // 单独加入这个技能不受影响
        assertThat(slugs(judged(SKILL).added())).isEqualTo(core);
    }

    @Test
    void 没有这个技能_没有官方题的技能() {
        assertError(() -> service.start(userId, "frontend"), ErrorCode.BAD_REQUEST);
        assertError(() -> service.start(userId, "project"), ErrorCode.BAD_REQUEST);
        String withoutTemplates = skillService.graph().skills().stream()
                .filter(s -> skillService.templates(s.slug()).isEmpty()).findFirst().orElseThrow().slug();
        assertError(() -> service.start(userId, withoutTemplates), ErrorCode.CONFLICT);
    }

    @Test
    void 模型出错时失败_重新发起代替原来那次() {
        redisKp("缓存雪崩");
        when(matcher.match(any(), anyList(), anyList())).thenThrow(new LlmException(ErrorCode.LLM_TIMEOUT));
        TemplateAdoptionView failed = judged(SKILL);
        assertThat(failed.status()).isEqualTo(AdoptionStatus.FAILED);
        assertThat(failed.error()).isEqualTo(ErrorCode.LLM_TIMEOUT.getMessage());
        assertError(() -> confirm(failed), ErrorCode.CONFLICT);

        doThrow(new IllegalStateException("意外")).when(matcher).match(any(), anyList(), anyList());
        assertThat(judged(SKILL).error()).isEqualTo(TemplateAdoptionService.UNEXPECTED);

        reset(matcher);
        matches(Map.of());
        TemplateAdoptionView ready = judged(SKILL);
        assertThat(service.unconfirmed(userId)).extracting(TemplateAdoptionView::id).containsExactly(ready.id());
    }

    @Test
    void 正在判断时不重复发起_范围不同的可以同时进行() {
        long first = service.start(userId, SKILL).id();
        assertThat(service.start(userId, SKILL).id()).isEqualTo(first);
        long required = service.start(userId, null).id();

        assertThat(required).isNotEqualTo(first);
        assertThat(service.unconfirmed(userId)).extracting(TemplateAdoptionView::id).containsExactly(required, first);
    }

    @Test
    void 队列满了和服务重启都标为失败() {
        executor().setFull(true);
        TemplateAdoptionView rejected = service.start(userId, SKILL);
        assertThat(rejected.status()).isEqualTo(AdoptionStatus.FAILED);
        assertThat(rejected.error()).isEqualTo(TemplateAdoptionService.QUEUE_FULL);

        executor().reset();
        long interrupted = service.start(userId, SKILL).id();
        assertThat(recovery.failInterrupted()).isPositive();
        assertThat(service.get(userId, interrupted).error()).isEqualTo(TemplateAdoptionRecovery.INTERRUPTED);
    }

    @Test
    void 别人的看不到也不能确认() {
        TemplateAdoptionView view = judged(SKILL);

        assertError(() -> service.get(userId + 500_000, view.id()), ErrorCode.NOT_FOUND);
        assertError(() -> service.confirm(userId + 500_000, view.id(), null), ErrorCode.NOT_FOUND);
    }

    // ---- 确认 ----

    @Test
    void 确认后已有的关联上_没有的排在待学最前面() {
        long old = redisKp("很早的题");
        long mine = redisKp("RDB 和 AOF 的区别");
        KnowledgePoint before = load(mine);
        matches(Map.of("redis.rdb-vs-aof", mine));

        TemplateAdoptionView confirmed = confirm(judged(SKILL));

        assertThat(confirmed.status()).isEqualTo(AdoptionStatus.CONFIRMED);
        assertThat(confirmed.confirmedAt()).isNotNull();
        assertThat(confirmed.matched()).extracting(AdoptionItem::decision).containsOnly(AdoptionDecision.LINKED);
        assertThat(confirmed.added()).extracting(AdoptionItem::decision).containsOnly(AdoptionDecision.ADDED);

        KnowledgePoint linked = load(mine);
        assertThat(linked.getTemplateSlug()).isEqualTo("redis.rdb-vs-aof");
        assertThat(linked.getTemplateVersion()).isEqualTo(1);
        assertThat(linked.getTopicSlug()).isEqualTo("redis.persistence");
        assertThat(linked.getTopicSource()).isEqualTo(TopicSource.TEMPLATE);
        assertThat(linked).extracting(KnowledgePoint::getTitle, KnowledgePoint::getSummary, KnowledgePoint::getType,
                        KnowledgePoint::getSortOrder)
                .containsExactly(before.getTitle(), before.getSummary(), before.getType(), before.getSortOrder());

        List<KnowledgePoint> all = all();
        List<String> added = core.stream().filter(s -> !s.equals("redis.rdb-vs-aof")).toList();
        assertThat(all.subList(0, added.size())).extracting(KnowledgePoint::getTemplateSlug).isEqualTo(added);
        assertThat(all.subList(added.size(), all.size())).extracting(KnowledgePoint::getId).containsExactly(old, mine);

        KnowledgePoint copy = all.getFirst();
        Template template = skillService.findTemplate(copy.getTemplateSlug()).orElseThrow();
        assertThat(copy.getTitle()).isEqualTo(template.title());
        assertThat(copy.getSummary()).isEqualTo(template.summary());
        assertThat(copy.getType().name()).isEqualTo(template.type());
        assertThat(copy.getSkillSlug()).isEqualTo(SKILL);
        assertThat(copy.getSkillSource()).isEqualTo(SkillSource.TEMPLATE);
        assertThat(copy.getTopicSlug()).isEqualTo(template.topic());
        // 参与调度，能在知识库里看、能学
        assertThat(reviewService.newKpIds(userId)).contains(copy.getId());
        assertThat(libraryService.detail(userId, copy.getId()).title()).isEqualTo(template.title());
        assertThat(knowledgePointService.studyMaterial(userId, copy.getId()).sourceQuestions()).isEmpty();
    }

    @Test
    void 默认的处理方式都能改() {
        long rdb = redisKp("RDB 和 AOF 的区别");
        long lock = redisKp("分布式锁");
        long expire = redisKp("过期删除");
        closest(Map.of("redis.rdb-vs-aof", new TemplateMatcher.Closest(rdb, List.of(), true),
                "redis.distributed-lock", new TemplateMatcher.Closest(lock, List.of(), true),
                "redis.expire-delete", new TemplateMatcher.Closest(expire, List.of("从节点"), false)));
        TemplateAdoptionView view = judged(SKILL);
        // 没够上的放在“加入”那一组，带着接近的那一道
        assertThat(slugs(view.matched())).containsExactlyInAnyOrder("redis.rdb-vs-aof", "redis.distributed-lock");
        assertThat(view.added()).filteredOn(item -> item.existing() != null).singleElement().satisfies(item -> {
            assertThat(item.template().slug()).isEqualTo("redis.expire-delete");
            assertThat(item.existing().id()).isEqualTo(expire);
        });

        service.confirm(userId, view.id(), new ConfirmAdoptionRequest(Map.of(
                "redis.rdb-vs-aof", AdoptionDecision.ADDED, "redis.distributed-lock", AdoptionDecision.SKIPPED,
                "redis.expire-delete", AdoptionDecision.LINKED, "redis.why-fast", AdoptionDecision.SKIPPED)));

        assertThat(load(rdb).getTemplateSlug()).isNull();
        assertThat(load(lock).getTemplateSlug()).isNull();
        assertThat(load(expire).getTemplateSlug()).isEqualTo("redis.expire-delete");
        assertThat(all()).extracting(KnowledgePoint::getTemplateSlug).contains("redis.rdb-vs-aof")
                .doesNotContain("redis.distributed-lock", "redis.why-fast");
        // 跳过的下次还能加入
        assertThat(slugs(judged(SKILL).added())).contains("redis.why-fast");
    }

    @Test
    void 改得不合理时不执行() {
        long mine = redisKp("分布式锁");
        closest(Map.of("redis.distributed-lock", new TemplateMatcher.Closest(mine, List.of(), false),
                "redis.sentinel", new TemplateMatcher.Closest(mine, List.of(), false)));
        TemplateAdoptionView view = judged(SKILL);

        // 不在结果里、没有接近的题、两道关联到同一个
        for (Map<String, AdoptionDecision> decisions : List.of(
                Map.of("redis.nothing", AdoptionDecision.SKIPPED),
                Map.of("redis.why-fast", AdoptionDecision.LINKED),
                Map.of("redis.distributed-lock", AdoptionDecision.LINKED, "redis.sentinel", AdoptionDecision.LINKED))) {
            assertError(() -> service.confirm(userId, view.id(), new ConfirmAdoptionRequest(decisions)), ErrorCode.BAD_REQUEST);
        }
        assertThat(all()).hasSize(1);
        assertThat(service.get(userId, view.id()).status()).isEqualTo(AdoptionStatus.READY);
    }

    @Test
    void 没判断完和确认过的不能确认() {
        TemplateAdoptionView running = service.start(userId, SKILL);
        assertError(() -> confirm(running), ErrorCode.CONFLICT);

        executor().runAll();
        confirm(running);
        assertError(() -> confirm(running), ErrorCode.CONFLICT);
        assertThat(all()).hasSize(core.size());
    }

    @Test
    void 都加入过之后没有可以加入的_删掉的重新复制() {
        confirm(judged(SKILL));
        assertError(() -> service.start(userId, SKILL), ErrorCode.CONFLICT);

        KnowledgePoint first = all().getFirst();
        knowledgePointService.delete(userId, List.of(first.getId()));
        TemplateAdoptionView again = judged(SKILL);
        assertThat(slugs(again.added())).containsExactly(first.getTemplateSlug());
        confirm(again);

        assertThat(all().getFirst()).satisfies(kp -> {
            assertThat(kp.getTemplateSlug()).isEqualTo(first.getTemplateSlug());
            assertThat(kp.getId()).isNotEqualTo(first.getId());
        });
    }

    @Test
    void 同一道题在两次加入里_后确认的要重新判断() {
        TemplateAdoptionView redis = judged(SKILL);
        TemplateAdoptionView required = judged(null);
        confirm(redis);

        assertError(() -> confirm(required), ErrorCode.CONFLICT);
        assertThat(all()).hasSize(core.size());
    }

    @Test
    void 对上的知识点删掉了要重新判断_改成加入就可以() {
        long mine = redisKp("RDB 和 AOF 的区别");
        matches(Map.of("redis.rdb-vs-aof", mine));
        TemplateAdoptionView view = judged(SKILL);
        knowledgePointService.delete(userId, List.of(mine));

        assertThat(service.get(userId, view.id()).matched()).extracting(item -> item.existing().id()).containsExactly(mine);
        assertError(() -> confirm(view), ErrorCode.CONFLICT);
        assertThat(all()).isEmpty();

        service.confirm(userId, view.id(), new ConfirmAdoptionRequest(Map.of("redis.rdb-vs-aof", AdoptionDecision.ADDED)));
        assertThat(all()).hasSize(core.size());
    }

    @Test
    void 对上的知识点换了技能_官方题升了版本_都要重新判断() {
        long mine = redisKp("RDB 和 AOF 的区别");
        matches(Map.of("redis.rdb-vs-aof", mine));
        TemplateAdoptionView moved = judged(SKILL);
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getSkillSlug, "mysql").eq(KnowledgePoint::getId, mine));
        assertError(() -> confirm(moved), ErrorCode.CONFLICT);

        matches(Map.of());
        TemplateAdoptionView outdated = judged(SKILL);
        TemplateAdoption row = adoptionMapper.selectById(outdated.id());
        adoptionMapper.update(new LambdaUpdateWrapper<TemplateAdoption>()
                .set(TemplateAdoption::getItems, row.getItems().replaceFirst("\"version\":1", "\"version\":0"))
                .eq(TemplateAdoption::getId, outdated.id()));
        assertError(() -> confirm(outdated), ErrorCode.CONFLICT);
    }

    // ---- 合并 ----

    @Test
    void 加入的官方题合并到自己的题上_关联跟着走() {
        long mine = redisKp("Redis 快的原因");
        confirm(judged(SKILL));
        long copy = all().stream().filter(kp -> "redis.why-fast".equals(kp.getTemplateSlug())).findFirst().orElseThrow().getId();

        knowledgePointService.merge(userId, mine, List.of(copy));

        assertThat(load(mine).getTemplateSlug()).isEqualTo("redis.why-fast");
        assertThat(load(mine).getTemplateVersion()).isEqualTo(1);
        assertError(() -> service.start(userId, SKILL), ErrorCode.CONFLICT);

        // 主知识点已经有官方题时不覆盖
        long another = all().stream().filter(kp -> "redis.common-types".equals(kp.getTemplateSlug())).findFirst().orElseThrow().getId();
        knowledgePointService.merge(userId, mine, List.of(another));
        assertThat(load(mine).getTemplateSlug()).isEqualTo("redis.why-fast");
    }

    @Test
    void 技能页说没加入几道_发起时就判断几道() {
        long own = redisKp("自己的");
        matches(Map.of(core.getFirst(), own));
        TemplateAdoptionView first = judged(SKILL);
        Map<String, AdoptionDecision> skipped = Map.of(core.getLast(), AdoptionDecision.SKIPPED);
        service.confirm(userId, first.id(), new ConfirmAdoptionRequest(skipped));

        int notAdded = skillProgressService.overview(userId).checklist().core().notAdded();
        TemplateAdoptionView checklist = judged(null);

        assertThat(notAdded).isEqualTo(checklist.matched().size() + checklist.added().size()).isPositive();
        assertThat(skillProgressService.detail(userId, SKILL).core().notAdded()).isEqualTo(1);
    }
}
