package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.wengu.common.exception.BusinessException;
import com.wengu.common.result.ErrorCode;
import com.wengu.common.time.StudyDay;
import com.wengu.knowledge.dto.CoreProgress;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.SkillBank;
import com.wengu.knowledge.dto.SkillDetail;
import com.wengu.knowledge.dto.SkillOverview;
import com.wengu.knowledge.dto.SkillProgress;
import com.wengu.knowledge.dto.SkillStatus;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.knowledge.mapper.KpCodeMapper;
import com.wengu.review.dto.CardProgress;
import com.wengu.review.service.ReviewService;
import com.wengu.skill.dto.Depth;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.dto.SkillGraph;
import com.wengu.skill.dto.Template;
import com.wengu.skill.dto.Tier;
import com.wengu.skill.dto.Topic;
import com.wengu.skill.service.SkillService;
import com.wengu.user.dto.SettingsView;
import com.wengu.user.service.UserSettingsService;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 技能页的统计（#141，决策 049、059）：每个技能学到了什么程度，以及不考虑哪些技能。
 * 官方核心题学到哪了（#144，决策 061 第 7 节）和用户自己的题分开数。题库页（#198）也在这里算，数法和技能页一样。
 * <p>
 * 和知识库列表一样，一次取出用户的全部知识点在内存里算：只有几百个，数量要全部算一遍，分着查反而更多次。
 */
@Service
public class SkillProgressService {

    static final String PROJECT_NAME = "项目经历";

    private static final String OTHER_NAME = "其他";

    private static final String NO_TOPIC_NAME = "没分主题";

    /** 题库页每个技能列出前几道主问 */
    static final int PREVIEW_SIZE = 3;

    private final KnowledgePointMapper knowledgePointMapper;
    private final KpCodeMapper kpCodeMapper;
    private final ReviewService reviewService;
    private final SkillService skillService;
    private final UserSettingsService settingsService;
    private final Clock clock;

    public SkillProgressService(KnowledgePointMapper knowledgePointMapper, KpCodeMapper kpCodeMapper,
                                ReviewService reviewService, SkillService skillService,
                                UserSettingsService settingsService, Clock clock) {
        this.knowledgePointMapper = knowledgePointMapper;
        this.kpCodeMapper = kpCodeMapper;
        this.reviewService = reviewService;
        this.skillService = skillService;
        this.settingsService = settingsService;
        this.clock = clock;
    }

    /** 一个知识点，和它的技能（取值见 {@link SkillValue}）、状态 */
    record Row(KnowledgePoint kp, String skill, SkillStatus status) {
    }

    /** 技能页：汇总、分三档的技能、项目经历、其他、不考虑的技能 */
    public SkillOverview overview(long userId) {
        List<Row> rows = rows(userId);
        Map<String, List<Row>> bySkill = rows.stream().collect(Collectors.groupingBy(Row::skill));
        Map<String, Row> byTemplate = byTemplate(rows);
        Set<String> ignored = settingsService.ignoredSkills(userId);
        List<Skill> skills = skillService.graph().skills();

        int skillCount = (int) skills.stream()
                .filter(skill -> progress(bySkill.getOrDefault(skill.slug(), List.of())).total() > 0)
                .count();
        List<SkillOverview.TierGroup> tiers = Arrays.stream(Tier.values())
                .map(tier -> new SkillOverview.TierGroup(tier, skills.stream()
                        .filter(skill -> skill.tier() == tier && !ignored.contains(skill.slug()))
                        .map(skill -> skillRow(skill, bySkill, byTemplate))
                        .toList()))
                .toList();
        return new SkillOverview(skillService.graph().name(), progress(rows), skillCount,
                checklist(userId, ignored, byTemplate), tiers,
                new SkillOverview.SkillRow(SkillService.PROJECT, PROJECT_NAME, null,
                        progress(bySkill.getOrDefault(SkillService.PROJECT, List.of())), null),
                new SkillOverview.SkillRow(SkillValue.OTHER, OTHER_NAME, null,
                        progress(bySkill.getOrDefault(SkillValue.OTHER, List.of())), null),
                skills.stream()
                        .filter(skill -> ignored.contains(skill.slug()))
                        .map(skill -> skillRow(skill, bySkill, byTemplate))
                        .toList());
    }

    /**
     * 题库页（#198，决策 065）：官方题按档位、技能列出来。必会清单和每个技能的核心题，数法和技能页一样。
     */
    public SkillBank bank(long userId) {
        Map<String, Row> byTemplate = byTemplate(rows(userId));
        Set<String> ignored = settingsService.ignoredSkills(userId);
        List<Skill> skills = skillService.graph().skills();
        List<SkillBank.TierGroup> tiers = Arrays.stream(Tier.values())
                .map(tier -> new SkillBank.TierGroup(tier, skills.stream()
                        .filter(skill -> skill.tier() == tier)
                        .map(skill -> bankSkill(skill, ignored.contains(skill.slug()), byTemplate))
                        .toList()))
                .toList();
        int templateCount = skills.stream().mapToInt(skill -> skillService.templates(skill.slug()).size()).sum();
        return new SkillBank(skillService.graph().name(), templateCount, checklist(userId, ignored, byTemplate),
                tiers);
    }

    private SkillBank.BankSkill bankSkill(Skill skill, boolean ignored, Map<String, Row> byTemplate) {
        List<Template> templates = skillService.templates(skill.slug());
        return new SkillBank.BankSkill(skill.slug(), skill.name(), skill.domain(), ignored,
                core(skillService.coreTemplates(skill.slug()), byTemplate),
                (int) templates.stream().filter(t -> t.depth() == Depth.DEEP).count(),
                templates.stream().filter(t -> t.depth() == Depth.MAIN).limit(PREVIEW_SIZE).map(Template::title).toList());
    }

    /**
     * 一个技能的详情，题目按主题分节。
     *
     * @param slug 官方技能的 slug、project 或 other
     * @throws BusinessException 不是上面几种时为 NOT_FOUND
     */
    public SkillDetail detail(long userId, String slug) {
        if (!SkillValue.isAssignable(slug, skillService)) {
            throw notFound(slug);
        }
        List<Row> all = rows(userId);
        // 从全部题里找：对应着这里的官方题的，可能被用户改到了别的技能
        Map<String, Row> byTemplate = byTemplate(all);
        List<Row> rows = all.stream()
                .filter(row -> row.skill().equals(slug))
                // 稳定排序：同一层保持取出时的学习顺序
                .sorted(Comparator.comparing(row -> row.kp().getType().depth()))
                .toList();
        return skillService.find(slug)
                .map(skill -> new SkillDetail(slug, skill.name(), skill.domain(), skill.tier(), skill.description(),
                        settingsService.ignoredSkills(userId).contains(slug), progress(rows),
                        core(skillService.coreTemplates(slug), byTemplate), topicSections(skill, rows, byTemplate)))
                .orElseGet(() -> new SkillDetail(slug, SkillService.PROJECT.equals(slug) ? PROJECT_NAME : OTHER_NAME,
                        null, null, null, false, progress(rows), null,
                        rows.isEmpty() ? List.of() : List.of(section(null, null, null, List.of(), rows))));
    }

    /** 不考虑这个技能：移到技能页最下面，知识点不动。重复标没有影响。 */
    public void ignore(long userId, String slug) {
        requireOfficial(slug);
        settingsService.ignoreSkill(userId, slug);
    }

    /** 恢复不考虑的技能；本来就没标的没有影响。 */
    public void restore(long userId, String slug) {
        requireOfficial(slug);
        settingsService.restoreSkill(userId, slug);
    }

    private void requireOfficial(String slug) {
        if (!skillService.exists(slug)) {
            throw notFound(slug);
        }
    }

    private static BusinessException notFound(String slug) {
        return new BusinessException(ErrorCode.NOT_FOUND, "没有这个技能：" + slug);
    }

    /** 用户的全部知识点（删除、合并掉的除外），按学习顺序。技能图（{@link SkillMapService}）也用它，两边的数量才对得上 */
    List<Row> rows(long userId) {
        List<KnowledgePoint> kps = knowledgePointMapper.selectList(new LambdaQueryWrapper<KnowledgePoint>()
                .select(KnowledgePoint::getId, KnowledgePoint::getTitle, KnowledgePoint::getType,
                        KnowledgePoint::getStatus, KnowledgePoint::getSkillSlug, KnowledgePoint::getSkillSource,
                        KnowledgePoint::getTopicSlug, KnowledgePoint::getTopicSource,
                        KnowledgePoint::getTemplateSlug)
                .eq(KnowledgePoint::getUserId, userId)
                .isNull(KnowledgePoint::getDeletedAt)
                .orderByAsc(KnowledgePoint::getSortOrder)
                .orderByAsc(KnowledgePoint::getId));
        Map<Long, CardProgress> cards = reviewService.progressOf(userId,
                kps.stream().map(KnowledgePoint::getId).toList());
        Set<Long> withCode = kpCodeMapper.kpIdsWithCode(userId);
        return kps.stream()
                .map(kp -> new Row(kp, SkillValue.of(kp, skillService),
                        SkillStatus.of(kp.getType().isScheduled(withCode.contains(kp.getId())), kp.getStatus(),
                                cards.get(kp.getId()))))
                .toList();
    }

    /**
     * 必会清单包括哪些技能：必会的，去掉用户不考虑的（决策 049 第 10 节）。
     * 加入整份清单（{@link TemplateAdoptionService}）也用它，页面上说没加入几道，加入时就判断几道。
     */
    static List<Skill> checklistSkills(SkillGraph graph, Set<String> ignored) {
        return graph.skills().stream()
                .filter(skill -> skill.tier() == Tier.REQUIRED && !ignored.contains(skill.slug()))
                .toList();
    }

    private SkillOverview.Checklist checklist(long userId, Set<String> ignored, Map<String, Row> byTemplate) {
        List<Skill> skills = checklistSkills(skillService.graph(), ignored);
        List<List<Template>> covered = skills.stream()
                .map(skill -> skillService.coreTemplates(skill.slug()))
                .filter(templates -> !templates.isEmpty())
                .toList();
        CoreProgress core = core(covered.stream().flatMap(List::stream).toList(), byTemplate);
        return core == null ? null : new SkillOverview.Checklist(core, skills.size(), covered.size(),
                pace(userId, core.progress().counts().get(SkillStatus.NEW)));
    }

    /**
     * 必会清单还要多久（#147，决策 062 第 5 节）：最近 {@link SkillOverview.Pace#MAX_DAYS} 个学习日的速度，
     * 开始学习不到这么久的从第一天算起。今天也算，学完一个马上有变化。
     *
     * @return 算不出来时为 null，页面不显示
     */
    private SkillOverview.Pace pace(long userId, int notLearned) {
        Instant firstReview = reviewService.firstReviewAt(userId).orElse(null);
        if (firstReview == null) {
            return null;
        }
        SettingsView settings = settingsService.get(userId);
        StudyDay today = StudyDay.of(Instant.now(clock), settings.zoneId(), settings.dayStartHour());
        LocalDate firstDate = StudyDay.of(firstReview, settings.zoneId(), settings.dayStartHour()).date();
        int days = (int) Math.min(SkillOverview.Pace.MAX_DAYS, ChronoUnit.DAYS.between(firstDate, today.date()) + 1);
        Instant start = StudyDay.ofDate(today.date().minusDays(days - 1), settings.zoneId(), settings.dayStartHour())
                .start();
        return SkillOverview.Pace.of(days, reviewService.countFirstReviews(userId, start, today.end()), notLearned);
    }

    /** 加入过的官方题各对应哪道题。正常一道只对应一个，万一有几个取学习顺序最前的，其余的照样显示在自己的题里 */
    private static Map<String, Row> byTemplate(List<Row> rows) {
        return rows.stream()
                .filter(row -> row.kp().getTemplateSlug() != null)
                .collect(Collectors.toMap(row -> row.kp().getTemplateSlug(), Function.identity(), (first, next) -> first));
    }

    /** 没有官方题时为 null */
    private static CoreProgress core(List<Template> templates, Map<String, Row> byTemplate) {
        if (templates.isEmpty()) {
            return null;
        }
        List<Row> added = templates.stream().map(t -> byTemplate.get(t.slug())).filter(Objects::nonNull).toList();
        int notAdded = templates.size() - added.size();
        List<SkillStatus> statuses = new ArrayList<>(added.stream().map(Row::status).toList());
        statuses.addAll(Collections.nCopies(notAdded, SkillStatus.NEW));
        return new CoreProgress(SkillProgress.of(statuses), notAdded);
    }

    private SkillOverview.SkillRow skillRow(Skill skill, Map<String, List<Row>> bySkill, Map<String, Row> byTemplate) {
        return new SkillOverview.SkillRow(skill.slug(), skill.name(), skill.domain(),
                progress(bySkill.getOrDefault(skill.slug(), List.of())),
                core(skillService.coreTemplates(skill.slug()), byTemplate));
    }

    /** 每个主题一节，没有题的也在；分不出主题的和还没分的合成最后一节，没有就不加 */
    private List<SkillDetail.Section> topicSections(Skill skill, List<Row> rows, Map<String, Row> byTemplate) {
        Map<String, List<Template>> templates = skillService.templates(skill.slug()).stream()
                .collect(Collectors.groupingBy(Template::topic));
        Map<String, List<Row>> byTopic = rows.stream().collect(Collectors.groupingBy(row -> {
            String topic = TopicValue.of(row.kp(), skillService);
            return SkillValue.UNCLASSIFIED.equals(topic) ? TopicValue.NONE : topic;
        }));
        List<SkillDetail.Section> sections = new ArrayList<>();
        for (Topic topic : skill.topics()) {
            List<Row> placed = byTopic.getOrDefault(topic.slug(), List.of());
            Set<Long> placedIds = placed.stream().map(row -> row.kp().getId()).collect(Collectors.toSet());
            List<SkillDetail.TemplateItem> official = templates.getOrDefault(topic.slug(), List.of()).stream()
                    .map(t -> templateItem(t, byTemplate.get(t.slug()), placedIds))
                    .toList();
            sections.add(section(topic.slug(), topic.name(), topic.description(), official, placed));
        }
        if (byTopic.containsKey(TopicValue.NONE)) {
            sections.add(section(TopicValue.NONE, NO_TOPIC_NAME, null, List.of(), byTopic.get(TopicValue.NONE)));
        }
        return sections;
    }

    /**
     * 对应着官方题的，只有就在这一节时才不重复列出。用户把它改到别处的，官方题留在官方的主题里，
     * 它照样列在用户放的地方：每一节的数量才和列出来的对得上。官方题撤下了的也照样列出。
     *
     * @param rows 用户放在这一节的题
     */
    private static SkillDetail.Section section(String slug, String name, String description,
                                               List<SkillDetail.TemplateItem> templates, List<Row> rows) {
        Set<Long> shown = templates.stream().map(SkillDetail.TemplateItem::kp).filter(Objects::nonNull)
                .map(SkillDetail.Item::id).collect(Collectors.toSet());
        return new SkillDetail.Section(slug, name, description, progress(rows), templates, rows.stream()
                .filter(row -> !shown.contains(row.kp().getId()))
                .map(SkillProgressService::item)
                .toList());
    }

    /**
     * @param row    对应的那道题；没加入时为 null
     * @param placed 用户放在这一节的题的 id
     */
    private static SkillDetail.TemplateItem templateItem(Template template, Row row, Set<Long> placed) {
        return new SkillDetail.TemplateItem(template.slug(), template.title(),
                KnowledgePointType.valueOf(template.type()), template.depth(), row == null ? null : item(row),
                row != null && placed.contains(row.kp().getId()), template.status());
    }

    private static SkillDetail.Item item(Row row) {
        return new SkillDetail.Item(row.kp().getId(), row.kp().getTitle(), row.kp().getType(), row.status());
    }

    static SkillProgress progress(List<Row> rows) {
        return SkillProgress.of(rows.stream().map(Row::status).toList());
    }
}
