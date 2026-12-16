package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.TestcontainersConfiguration;
import com.wengu.common.exception.BusinessException;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.LibrarySort;
import com.wengu.knowledge.dto.LibraryView;
import com.wengu.knowledge.dto.Mastery;
import com.wengu.knowledge.dto.SkillDetail;
import com.wengu.knowledge.dto.SkillOverview;
import com.wengu.knowledge.dto.SkillProgress;
import com.wengu.knowledge.dto.SkillStatus;
import com.wengu.knowledge.dto.SortDirection;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.entity.KpCode;
import com.wengu.knowledge.entity.SkillSource;
import com.wengu.knowledge.entity.TopicSource;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.knowledge.mapper.KpCodeMapper;
import com.wengu.review.entity.CardState;
import com.wengu.review.fsrs.State;
import com.wengu.review.mapper.CardStateMapper;
import com.wengu.skill.dto.Skill;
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
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/** 技能页的统计、不考虑和恢复（#141，决策 059）。真实 MySQL，图谱用正式的那一张。 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class SkillProgressServiceTest {

    private static final long USER_ID = 1L;
    private static final long OTHER_USER_ID = 2L;
    private static final Instant NOW = Instant.parse("2026-12-11T02:00:00Z");

    @TestBean(name = "clock")
    private Clock clock;

    static Clock clock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }

    @Autowired
    private SkillProgressService skillProgressService;

    @Autowired
    private KnowledgeLibraryService libraryService;

    @Autowired
    private KnowledgePointService knowledgePointService;

    @Autowired
    private SkillService skillService;

    @Autowired
    private KnowledgePointMapper knowledgePointMapper;

    @Autowired
    private CardStateMapper cardStateMapper;

    @Autowired
    private KpCodeMapper kpCodeMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc.update("INSERT IGNORE INTO user_settings (user_id, daily_new_limit, timezone, day_start_hour)"
                + " VALUES (1, 3, 'Asia/Shanghai', 4)");
        jdbc.update("UPDATE user_settings SET ignored_skills = NULL WHERE user_id = 1");
        kpCodeMapper.delete(null);
        cardStateMapper.delete(null);
        knowledgePointMapper.delete(null);
    }

    /** 建一个知识点并直接写好技能和主题；skill 为 null 表示还没分，topic 为 null 表示还没分主题 */
    private long add(KnowledgePointType type, String title, String skill, String topic) {
        return add(USER_ID, type, title, skill, topic);
    }

    private long add(long userId, KnowledgePointType type, String title, String skill, String topic) {
        long id = knowledgePointService.create(userId, null,
                List.of(new KnowledgePointService.NewKnowledgePoint(type, title, "要点", null))).getFirst();
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .eq(KnowledgePoint::getId, id)
                .set(KnowledgePoint::getSkillSlug, skill == null ? null : SkillValue.toSlug(skill))
                .set(KnowledgePoint::getSkillSource, skill == null ? null : SkillSource.AI)
                .set(KnowledgePoint::getTopicSlug, topic == null ? null : TopicValue.toSlug(topic))
                .set(KnowledgePoint::getTopicSource, topic == null ? null : TopicSource.AI));
        return id;
    }

    private long concept(String title, String skill, String topic) {
        return add(KnowledgePointType.CONCEPT, title, skill, topic);
    }

    /** 改成 daysAgo 天前复习过 */
    private void reviewed(long kpId, double stability, int daysAgo) {
        cardStateMapper.update(new LambdaUpdateWrapper<CardState>()
                .eq(CardState::getKpId, kpId)
                .set(CardState::getState, State.REVIEW)
                .set(CardState::getStep, null)
                .set(CardState::getStability, stability)
                .set(CardState::getDifficulty, 5.0)
                .set(CardState::getDue, NOW)
                .set(CardState::getLastReview, NOW.minus(Duration.ofDays(daysAgo))));
    }

    private static SkillOverview.SkillRow row(SkillOverview overview, String slug) {
        return overview.tiers().stream().flatMap(group -> group.skills().stream())
                .filter(skill -> skill.slug().equals(slug))
                .findFirst().orElseThrow();
    }

    private static void assertCounts(SkillProgress progress, int solid, int known, int learned, int dimmed, int fresh,
                                     int recordOnly) {
        assertThat(progress.counts().values()).containsExactly(solid, known, learned, dimmed, fresh, recordOnly);
        assertThat(progress.total()).isEqualTo(solid + known + learned + dimmed + fresh);
    }

    @Test
    void 每个技能按状态统计_很久没复习的变暗() {
        reviewed(concept("牢固", "redis", null), 30, 1);
        // 稳定性一样，120 天没复习：可提取率降到 0.8 以下
        reviewed(concept("变暗", "redis", null), 30, 120);
        reviewed(concept("学过", "redis", null), 3, 1);
        concept("没学", "redis", null);
        knowledgePointService.markKnown(USER_ID, List.of(concept("已会", "redis", null)));
        long suspended = concept("暂停", "redis", null);
        knowledgePointService.suspend(USER_ID, List.of(suspended));
        add(KnowledgePointType.EXPERIENCE, "只收录", "redis", null);
        knowledgePointService.delete(USER_ID, List.of(concept("删除的", "redis", null)));
        add(OTHER_USER_ID, KnowledgePointType.CONCEPT, "别人的", "redis", null);

        SkillOverview overview = skillProgressService.overview(USER_ID);

        assertCounts(row(overview, "redis").progress(), 1, 1, 1, 1, 2, 1);
        assertCounts(overview.progress(), 1, 1, 1, 1, 2, 1);
        assertThat(overview.skillCount()).isEqualTo(1);
    }

    @Test
    void 技能按档位分组_顺序同图谱_没有知识点的也在() {
        SkillOverview overview = skillProgressService.overview(USER_ID);

        assertThat(overview.graphName()).isEqualTo(skillService.graph().name());
        assertThat(overview.tiers()).extracting(SkillOverview.TierGroup::tier).containsExactly(Tier.values());
        for (SkillOverview.TierGroup group : overview.tiers()) {
            assertThat(group.skills()).extracting(SkillOverview.SkillRow::slug).containsExactlyElementsOf(
                    skillService.graph().skills().stream().filter(s -> s.tier() == group.tier()).map(Skill::slug).toList());
        }
        assertCounts(row(overview, "mysql").progress(), 0, 0, 0, 0, 0, 0);
        assertThat(row(overview, "mysql").domain()).isEqualTo("存储");
        assertThat(overview.skillCount()).isZero();
        assertThat(overview.ignored()).isEmpty();
    }

    @Test
    void 各技能的数量加起来和知识库对得上() {
        concept("a", "redis", "redis.overview");
        reviewed(concept("b", "mysql", null), 30, 1);
        concept("c", "docker", null);
        concept("d", SkillValue.OTHER, null);
        concept("e", SkillService.PROJECT, null);
        concept("f", null, null);
        // 图谱里已经没有的技能按“其他”算，和知识库的筛选一致
        concept("g", "removed-skill", null);
        add(KnowledgePointType.EXPERIENCE, "h", "scenarios", null);
        add(KnowledgePointType.EXPERIENCE, "i", SkillService.PROJECT, null);
        skillProgressService.ignore(USER_ID, "docker");

        SkillOverview overview = skillProgressService.overview(USER_ID);

        LibraryView library = library(null);
        assertThat(overview.progress().total())
                .isEqualTo(library.total() - library.counts().get(Mastery.RECORD_ONLY)).isEqualTo(7);
        List<SkillOverview.SkillRow> rows = Stream.of(
                        overview.tiers().stream().flatMap(group -> group.skills().stream()),
                        overview.ignored().stream(), Stream.of(overview.project(), overview.other()))
                .flatMap(s -> s).toList();
        for (SkillOverview.SkillRow row : rows) {
            LibraryView filtered = library(row.slug());
            assertThat(row.progress().total()).as(row.slug())
                    .isEqualTo(filtered.items().size() - filtered.counts().get(Mastery.RECORD_ONLY));
            assertThat(row.progress().counts().get(SkillStatus.RECORD_ONLY)).as(row.slug())
                    .isEqualTo(filtered.counts().get(Mastery.RECORD_ONLY));
        }
        int unclassified = library(SkillValue.UNCLASSIFIED).items().size();
        assertThat(rows.stream().mapToInt(row -> row.progress().total()).sum() + unclassified)
                .isEqualTo(overview.progress().total());
        assertThat(overview.other().progress().total()).isEqualTo(2);
        // 只有只收录的技能不算；不考虑的算
        assertThat(overview.skillCount()).isEqualTo(3);
    }

    private LibraryView library(String skill) {
        return libraryService.list(USER_ID, null, null, skill, LibrarySort.ORDER, SortDirection.ASC);
    }

    @Test
    void 详情按主题分节_节内按深度排_没分主题的在最后() {
        long practice = add(KnowledgePointType.TROUBLESHOOTING, "慢查询怎么排查？", "mysql", "mysql.index");
        long mechanism = add(KnowledgePointType.MECHANISM, "回表是怎么回事？", "mysql", "mysql.index");
        long experience = add(KnowledgePointType.EXPERIENCE, "你在项目中怎么设计索引的？", "mysql", "mysql.index");
        long concept = concept("什么是覆盖索引？", "mysql", "mysql.index");
        long enumeration = add(KnowledgePointType.ENUMERATION, "索引有哪些？", "mysql", "mysql.index");
        long none = concept("分不出的", "mysql", TopicValue.NONE);
        long unclassified = concept("还没分主题的", "mysql", null);
        long removed = concept("主题已经不在了", "mysql", "mysql.removed");
        concept("别的技能", "redis", "redis.overview");

        SkillDetail detail = skillProgressService.detail(USER_ID, "mysql");

        Skill mysql = skillService.find("mysql").orElseThrow();
        assertThat(detail.name()).isEqualTo("MySQL");
        assertThat(detail.tier()).isEqualTo(Tier.REQUIRED);
        assertThat(detail.description()).isEqualTo(mysql.description());
        assertThat(detail.ignored()).isFalse();
        assertCounts(detail.progress(), 0, 0, 0, 0, 7, 1);
        assertThat(detail.sections()).extracting(SkillDetail.Section::slug).containsExactlyElementsOf(
                Stream.concat(mysql.topics().stream().map(t -> t.slug()), Stream.of(TopicValue.NONE)).toList());
        assertThat(detail.sections().getFirst().name()).isEqualTo("总览");
        assertThat(detail.sections().getFirst().items()).isEmpty();

        SkillDetail.Section index = detail.sections().get(1);
        assertThat(index.items()).extracting(SkillDetail.Item::id)
                .containsExactly(concept, enumeration, mechanism, practice, experience);
        assertThat(index.items().getLast().status()).isEqualTo(SkillStatus.RECORD_ONLY);
        assertCounts(index.progress(), 0, 0, 0, 0, 4, 1);
        assertThat(detail.sections().getLast().name()).isEqualTo("没分主题");
        assertThat(detail.sections().getLast().items()).extracting(SkillDetail.Item::id)
                .containsExactly(none, unclassified, removed);
    }

    @Test
    void 没有没分主题的题时不加那一节() {
        concept("什么是覆盖索引？", "mysql", "mysql.index");

        assertThat(skillProgressService.detail(USER_ID, "mysql").sections())
                .extracting(SkillDetail.Section::slug).doesNotContain(TopicValue.NONE);
    }

    @Test
    void 项目经历和其他不分主题_只有一节() {
        long mechanism = add(KnowledgePointType.MECHANISM, "流式响应怎么做的？", SkillService.PROJECT, null);
        long concept = concept("什么是 SSE？", SkillService.PROJECT, null);

        SkillDetail project = skillProgressService.detail(USER_ID, SkillService.PROJECT);

        assertThat(project.name()).isEqualTo("项目经历");
        assertThat(project.tier()).isNull();
        assertThat(project.sections()).singleElement().satisfies(section -> {
            assertThat(section.slug()).isNull();
            assertThat(section.items()).extracting(SkillDetail.Item::id).containsExactly(concept, mechanism);
        });
        SkillDetail other = skillProgressService.detail(USER_ID, SkillValue.OTHER);
        assertThat(other.name()).isEqualTo("其他");
        assertThat(other.sections()).isEmpty();
    }

    @Test
    void 带源码的个人经历题参与调度_算没学_没源码的只收录() {
        long withCode = add(KnowledgePointType.EXPERIENCE, "你的项目里怎么做重试的？", SkillService.PROJECT, null);
        add(KnowledgePointType.EXPERIENCE, "讲讲你的项目", SkillService.PROJECT, null);
        KpCode code = new KpCode();
        code.setKpId(withCode);
        code.setUserId(USER_ID);
        code.setSourceId(1L);
        code.setEvidence("[]");
        code.setUnverifiable("[]");
        code.setPrerequisites("[]");
        kpCodeMapper.insert(code);

        assertCounts(skillProgressService.overview(USER_ID).project().progress(), 0, 0, 0, 0, 1, 1);
    }

    @Test
    void 不考虑的技能单独列出_能恢复_知识点不动() {
        concept("什么是镜像？", "docker", null);

        skillProgressService.ignore(USER_ID, "git");
        skillProgressService.ignore(USER_ID, "docker");
        skillProgressService.ignore(USER_ID, "docker");

        SkillOverview ignored = skillProgressService.overview(USER_ID);
        // 按图谱顺序：git 在 docker 前面
        assertThat(ignored.ignored()).extracting(SkillOverview.SkillRow::slug, r -> r.progress().total())
                .containsExactly(tuple("git", 0), tuple("docker", 1));
        assertThat(ignored.tiers()).flatExtracting(SkillOverview.TierGroup::skills)
                .extracting(SkillOverview.SkillRow::slug).doesNotContain("git", "docker");
        assertThat(ignored.progress().total()).isEqualTo(1);
        assertThat(skillProgressService.detail(USER_ID, "docker").ignored()).isTrue();

        skillProgressService.restore(USER_ID, "docker");

        SkillOverview restored = skillProgressService.overview(USER_ID);
        assertThat(restored.ignored()).extracting(SkillOverview.SkillRow::slug).containsExactly("git");
        assertThat(row(restored, "docker").progress().total()).isEqualTo(1);
    }

    @Test
    void 只有官方技能能标为不考虑_没有的技能查不到详情() {
        for (String slug : List.of(SkillService.PROJECT, SkillValue.OTHER, SkillValue.UNCLASSIFIED, "frontend")) {
            assertNotFound(() -> skillProgressService.ignore(USER_ID, slug));
            assertNotFound(() -> skillProgressService.restore(USER_ID, slug));
        }
        assertNotFound(() -> skillProgressService.detail(USER_ID, SkillValue.UNCLASSIFIED));
        assertNotFound(() -> skillProgressService.detail(USER_ID, "frontend"));
    }

    private static void assertNotFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }
}
