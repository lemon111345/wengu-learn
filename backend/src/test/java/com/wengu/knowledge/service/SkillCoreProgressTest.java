package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.TestcontainersConfiguration;
import com.wengu.knowledge.dto.CoreProgress;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.SkillBank;
import com.wengu.knowledge.dto.SkillDetail;
import com.wengu.knowledge.dto.SkillOverview;
import com.wengu.knowledge.dto.SkillStatus;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.entity.SkillSource;
import com.wengu.knowledge.entity.TopicSource;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.review.entity.ReviewLog;
import com.wengu.review.fsrs.Rating;
import com.wengu.review.fsrs.State;
import com.wengu.review.mapper.ReviewLogMapper;
import com.wengu.skill.dto.Depth;
import com.wengu.skill.dto.Template;
import com.wengu.skill.dto.Tier;
import com.wengu.skill.service.SkillService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * 技能页上的官方核心题和必会清单（#144，决策 061 第 7 节）。真实 MySQL，官方题用仓库里的 Redis 那一份（草稿默认可见）。
 * 每个测试用一个新的用户 id。
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class SkillCoreProgressTest {

    private static final AtomicLong NEXT_USER = new AtomicLong(System.nanoTime() % 1_000_000 + 4_000_000);

    private static final String SKILL = "redis";
    private static final String TOPIC = "redis.persistence";
    /** 这个主题下的主问和深挖 */
    private static final String MAIN = "redis.rdb-vs-aof";
    private static final String DEEP = "redis.aof-rewrite";

    /** 北京时间 12 月 16 日 10:00，这个学习日从 12 月 15 日 20:00Z 开始 */
    private static final Instant NOW = Instant.parse("2026-12-16T02:00:00Z");
    private static final Instant DAY_START = Instant.parse("2026-12-15T20:00:00Z");

    @TestBean(name = "clock")
    private Clock clock;

    static Clock clock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }

    @Autowired
    private SkillProgressService service;

    @Autowired
    private ReviewLogMapper reviewLogMapper;

    @Autowired
    private SkillMapService mapService;

    @Autowired
    private KnowledgePointService knowledgePointService;

    @Autowired
    private SkillService skillService;

    @Autowired
    private KnowledgePointMapper knowledgePointMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private long userId;
    private int coreCount;

    @BeforeEach
    void setUp() {
        userId = NEXT_USER.getAndIncrement();
        jdbc.update("INSERT INTO user_settings (user_id, daily_new_limit, timezone, day_start_hour)"
                + " VALUES (?, 3, 'Asia/Shanghai', 4)", userId);
        coreCount = skillService.coreTemplates(SKILL).size();
    }

    /** 建一个知识点，直接写好技能、主题和对应的官方题；template 为 null 是自己的题 */
    private long kp(String title, String skill, String topic, String template) {
        long id = knowledgePointService.create(userId, null, List.of(
                new KnowledgePointService.NewKnowledgePoint(KnowledgePointType.CONCEPT, title, "要点", null))).getFirst();
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .eq(KnowledgePoint::getId, id)
                .set(KnowledgePoint::getSkillSlug, skill).set(KnowledgePoint::getSkillSource, SkillSource.USER)
                .set(KnowledgePoint::getTopicSlug, topic).set(KnowledgePoint::getTopicSource, TopicSource.USER)
                .set(KnowledgePoint::getTemplateSlug, template)
                .set(KnowledgePoint::getTemplateVersion, template == null ? null : 1));
        return id;
    }

    private long known(long id) {
        knowledgePointService.markKnown(userId, List.of(id));
        return id;
    }

    private CoreProgress core(String skill) {
        return service.overview(userId).tiers().stream().flatMap(group -> group.skills().stream())
                .filter(row -> row.slug().equals(skill)).findFirst().orElseThrow().core();
    }

    private static void assertCore(CoreProgress core, int known, int fresh, int notAdded) {
        assertThat(core.progress().total()).isEqualTo(known + fresh);
        assertThat(core.progress().counts()).containsEntry(SkillStatus.KNOWN, known).containsEntry(SkillStatus.NEW, fresh);
        assertThat(core.notAdded()).isEqualTo(notAdded);
    }

    private SkillDetail.Section section(String skill, String topic) {
        return service.detail(userId, skill).sections().stream()
                .filter(s -> topic.equals(s.slug())).findFirst().orElseThrow();
    }

    private static SkillDetail.TemplateItem template(SkillDetail.Section section, String slug) {
        return section.templates().stream().filter(t -> t.slug().equals(slug)).findFirst().orElseThrow();
    }

    @Test
    void 没加入的核心题算没学_加入过的用那道题的状态_深挖不算() {
        assertCore(core(SKILL), 0, coreCount, coreCount);

        known(kp("对应主问", SKILL, TOPIC, MAIN));
        known(kp("对应深挖", SKILL, TOPIC, DEEP));
        known(kp("自己的", SKILL, TOPIC, null));

        assertCore(core(SKILL), 1, coreCount - 1, coreCount - 1);
        assertThat(service.detail(userId, SKILL).core()).isEqualTo(core(SKILL));
    }

    @Test
    void 删掉的不算加入过() {
        long id = known(kp("删掉的", SKILL, TOPIC, MAIN));
        knowledgePointService.delete(userId, List.of(id));

        assertCore(core(SKILL), 0, coreCount, coreCount);
        assertThat(template(section(SKILL, TOPIC), MAIN).kp()).isNull();
    }

    @Test
    void 自己的题的数量不受官方题影响_技能图也一样() {
        kp("自己的", SKILL, TOPIC, null);

        SkillOverview overview = service.overview(userId);
        assertThat(overview.progress().total()).isEqualTo(1);
        assertThat(overview.skillCount()).isEqualTo(1);
        assertThat(section(SKILL, TOPIC).progress().total()).isEqualTo(1);
        assertThat(mapService.map(userId).topicCount()).isEqualTo(1);
        assertThat(mapService.map(userId).progress()).isEqualTo(overview.progress());
    }

    @Test
    void 必会清单合起来算_说明几个技能有官方题_不考虑的去掉() {
        known(kp("对应主问", SKILL, TOPIC, MAIN));
        List<String> required = skillService.graph().skills().stream()
                .filter(s -> s.tier() == Tier.REQUIRED).map(s -> s.slug()).toList();
        int covered = (int) required.stream().filter(s -> !skillService.coreTemplates(s).isEmpty()).count();
        int total = required.stream().mapToInt(s -> skillService.coreTemplates(s).size()).sum();

        SkillOverview.Checklist checklist = service.overview(userId).checklist();
        assertThat(checklist.skillCount()).isEqualTo(required.size());
        assertThat(checklist.coveredCount()).isEqualTo(covered);
        assertCore(checklist.core(), 1, total - 1, total - 1);

        service.ignore(userId, "mysql");
        assertThat(service.overview(userId).checklist().skillCount()).isEqualTo(required.size() - 1);

        // 有官方题的都不考虑时，没有清单；不考虑的技能自己的核心题照样给
        required.stream().filter(s -> !skillService.coreTemplates(s).isEmpty()).forEach(s -> service.ignore(userId, s));
        SkillOverview overview = service.overview(userId);
        assertThat(overview.checklist()).isNull();
        assertThat(overview.ignored()).filteredOn(row -> row.slug().equals(SKILL)).singleElement()
                .satisfies(row -> assertCore(row.core(), 1, coreCount - 1, coreCount - 1));
    }

    // ---- 必会清单还要多久（#147，决策 062 第 5 节） ----

    private static final AtomicLong NEXT_KP = new AtomicLong(1);

    /** 在某个时刻学了一个：first 为 true 是新学，否则是复习 */
    private void log(Instant at, boolean first) {
        ReviewLog log = new ReviewLog();
        log.setUserId(userId);
        log.setKpId(NEXT_KP.getAndIncrement());
        log.setRatingUser(Rating.GOOD);
        log.setStateBefore(State.LEARNING);
        log.setFirstReview(first);
        log.setReviewedAt(at);
        reviewLogMapper.insert(log);
    }

    /** 今天往前第 n 个学习日的开始，0 是今天 */
    private static Instant dayStart(int n) {
        return DAY_START.minus(Duration.ofDays(n));
    }

    private SkillOverview.Pace pace() {
        return service.overview(userId).checklist().pace();
    }

    private int notLearned() {
        return service.overview(userId).checklist().core().progress().counts().get(SkillStatus.NEW);
    }

    @Test
    void 还要多久_按最近28个学习日的新学算_复习和更早的不算() {
        log(dayStart(27).minusMillis(1), true);
        log(dayStart(27), true);
        log(dayStart(10), true);
        log(dayStart(10), false);
        log(NOW, true);

        SkillOverview.Pace pace = pace();

        assertThat(pace.days()).isEqualTo(28);
        assertThat(pace.learned()).isEqualTo(3);
        assertThat(pace.daysLeft()).isEqualTo((int) Math.ceil(notLearned() * 28 / 3.0));
    }

    @Test
    void 还要多久_开始学习不满28天的按实际天数_不满7天的不给() {
        // 今天是第 6 天：第一次学习在分界时刻前一毫秒，算前一个学习日，就是第 7 天
        log(dayStart(5), true);
        assertThat(pace()).isNull();

        log(dayStart(5).minusMillis(1), true);
        assertThat(pace()).isEqualTo(new SkillOverview.Pace(7, 2, (int) Math.ceil(notLearned() * 7 / 2.0)));
    }

    @Test
    void 还要多久_没学过和最近没有新学时不给() {
        assertThat(pace()).isNull();

        log(dayStart(40), true);
        log(dayStart(3), false);
        assertThat(pace()).isNull();
    }

    @Test
    void 还要多久_向上取整_核心题都学过了不给() {
        assertThat(SkillOverview.Pace.of(28, 10, 46)).isEqualTo(new SkillOverview.Pace(28, 10, 129));
        assertThat(SkillOverview.Pace.of(28, 28, 3).daysLeft()).isEqualTo(3);
        assertThat(SkillOverview.Pace.of(28, 60, 1).daysLeft()).isEqualTo(1);
        assertThat(SkillOverview.Pace.of(28, 10, 0)).isNull();
    }

    @Test
    void 详情里官方题按文件顺序放在自己的主题_对应的题不重复列出() {
        long linked = known(kp("我的写法", SKILL, TOPIC, MAIN));
        long own = kp("自己的", SKILL, TOPIC, null);

        SkillDetail detail = service.detail(userId, SKILL);

        assertThat(detail.sections()).flatExtracting(SkillDetail.Section::templates)
                .extracting(SkillDetail.TemplateItem::slug).containsExactlyInAnyOrderElementsOf(
                        skillService.templates(SKILL).stream().map(Template::slug).toList());
        SkillDetail.Section section = section(SKILL, TOPIC);
        assertThat(section.templates()).extracting(SkillDetail.TemplateItem::slug, SkillDetail.TemplateItem::depth)
                .containsExactly(tuple(MAIN, Depth.MAIN), tuple(DEEP, Depth.DEEP));
        // 标题和类型是官方题的，状态和跳转用自己那道的
        SkillDetail.TemplateItem main = template(section, MAIN);
        // 有没有人审核过照官方题的状态返回，页面据此写明
        assertThat(main.status()).isEqualTo(skillService.findTemplate(MAIN).orElseThrow().status());
        assertThat(main.title()).isEqualTo(skillService.findTemplate(MAIN).orElseThrow().title());
        assertThat(main.type()).isEqualTo(KnowledgePointType.COMPARISON);
        assertThat(main.kp()).isEqualTo(
                new SkillDetail.Item(linked, "我的写法", KnowledgePointType.CONCEPT, SkillStatus.KNOWN));
        assertThat(main.inSection()).isTrue();
        assertThat(template(section, DEEP).kp()).isNull();
        assertThat(template(section, DEEP).inSection()).isFalse();
        assertThat(section.items()).extracting(SkillDetail.Item::id).containsExactly(own);
        assertThat(section.progress().total()).isEqualTo(2);
    }

    @Test
    void 改到别处的题_官方题留在原来的主题_题也列在用户放的地方() {
        long otherTopic = known(kp("换了主题", SKILL, "redis.ha", MAIN));
        long otherSkill = known(kp("换了技能", "mysql", "mysql.overview", DEEP));

        SkillDetail.Section official = section(SKILL, TOPIC);
        assertThat(template(official, MAIN).kp().id()).isEqualTo(otherTopic);
        assertThat(template(official, DEEP).kp().id()).isEqualTo(otherSkill);
        // 不算在这一节：技能图上画在用户放的地方
        assertThat(official.templates()).noneMatch(SkillDetail.TemplateItem::inSection);
        assertThat(official.items()).isEmpty();
        assertThat(official.progress().total()).isZero();
        assertThat(section(SKILL, "redis.ha").items()).extracting(SkillDetail.Item::id).containsExactly(otherTopic);
        assertThat(section("mysql", "mysql.overview").items()).extracting(SkillDetail.Item::id).containsExactly(otherSkill);
        assertCore(core(SKILL), 1, coreCount - 1, coreCount - 1);
    }

    @Test
    void 官方题撤下了_对应的题当作自己的题() {
        long id = kp("官方题没了", SKILL, TOPIC, "redis.removed");

        assertThat(section(SKILL, TOPIC).items()).extracting(SkillDetail.Item::id).containsExactly(id);
        assertCore(core(SKILL), 0, coreCount, coreCount);
    }

    // ---- 题库页（#198，决策 065） ----

    private static SkillBank.BankSkill bankSkill(SkillBank bank, String slug) {
        return bank.tiers().stream().flatMap(group -> group.skills().stream())
                .filter(skill -> skill.slug().equals(slug)).findFirst().orElseThrow();
    }

    @Test
    void 题库_全部技能按档位列出_不考虑的也在() {
        service.ignore(userId, "mysql");

        SkillBank bank = service.bank(userId);
        List<String> expected = Arrays.stream(Tier.values())
                .flatMap(tier -> skillService.graph().skills().stream().filter(s -> s.tier() == tier))
                .map(s -> s.slug()).toList();
        assertThat(bank.tiers()).extracting(SkillBank.TierGroup::tier).containsExactly(Tier.values());
        assertThat(bank.tiers()).flatExtracting(SkillBank.TierGroup::skills).extracting(SkillBank.BankSkill::slug)
                .containsExactlyElementsOf(expected);
        assertThat(bankSkill(bank, "mysql").ignored()).isTrue();
        assertThat(bankSkill(bank, "mysql").core()).isNotNull();
        assertThat(bankSkill(bank, SKILL).ignored()).isFalse();
        assertThat(bank.templateCount()).isEqualTo(skillService.graph().skills().stream()
                .mapToInt(s -> skillService.templates(s.slug()).size()).sum());
    }

    @Test
    void 题库_核心题和必会清单和技能页一样_深挖单独数_列出前几道主问() {
        known(kp("对应主问", SKILL, TOPIC, MAIN));

        SkillBank bank = service.bank(userId);
        assertThat(bank.checklist()).isEqualTo(service.overview(userId).checklist());
        SkillBank.BankSkill redis = bankSkill(bank, SKILL);
        assertThat(redis.core()).isEqualTo(core(SKILL));
        List<Template> templates = skillService.templates(SKILL);
        assertThat(redis.deepCount()).isEqualTo(templates.stream().filter(t -> t.depth() == Depth.DEEP).count());
        assertThat(redis.preview()).containsExactlyElementsOf(templates.stream()
                .filter(t -> t.depth() == Depth.MAIN).limit(SkillProgressService.PREVIEW_SIZE).map(Template::title).toList());
        assertThat(redis.preview()).hasSize(SkillProgressService.PREVIEW_SIZE);
    }

    @Test
    void 题库_没有官方题的技能没有核心题和标题() {
        SkillBank bank = service.bank(userId);
        assertThat(bank.tiers()).flatExtracting(SkillBank.TierGroup::skills)
                .filteredOn(skill -> skillService.templates(skill.slug()).isEmpty())
                .isNotEmpty()
                .allSatisfy(skill -> {
                    assertThat(skill.core()).isNull();
                    assertThat(skill.deepCount()).isZero();
                    assertThat(skill.preview()).isEmpty();
                });
    }

    @Test
    void 没有官方题的技能和项目经历_其他都没有核心题() {
        kp("项目里的", SkillService.PROJECT, null, null);

        SkillOverview overview = service.overview(userId);
        assertThat(overview.project().core()).isNull();
        assertThat(overview.other().core()).isNull();
        assertThat(overview.tiers()).flatExtracting(SkillOverview.TierGroup::skills).allSatisfy(row ->
                assertThat(row.core() == null).as(row.slug()).isEqualTo(skillService.coreTemplates(row.slug()).isEmpty()));
        SkillDetail project = service.detail(userId, SkillService.PROJECT);
        assertThat(project.core()).isNull();
        assertThat(project.sections()).singleElement().satisfies(s -> assertThat(s.templates()).isEmpty());
    }
}
