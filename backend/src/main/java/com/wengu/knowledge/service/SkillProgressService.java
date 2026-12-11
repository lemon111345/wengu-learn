package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.wengu.common.exception.BusinessException;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.SkillDetail;
import com.wengu.knowledge.dto.SkillOverview;
import com.wengu.knowledge.dto.SkillProgress;
import com.wengu.knowledge.dto.SkillStatus;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.knowledge.mapper.KpCodeMapper;
import com.wengu.review.dto.CardProgress;
import com.wengu.review.service.ReviewService;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.dto.Tier;
import com.wengu.skill.dto.Topic;
import com.wengu.skill.service.SkillService;
import com.wengu.user.service.UserSettingsService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 技能页的统计（#141，决策 049、059）：每个技能学到了什么程度，以及不考虑哪些技能。
 * <p>
 * 和知识库列表一样，一次取出用户的全部知识点在内存里算：只有几百个，数量要全部算一遍，分着查反而更多次。
 */
@Service
public class SkillProgressService {

    static final String PROJECT_NAME = "项目经历";

    private static final String OTHER_NAME = "其他";

    private static final String NO_TOPIC_NAME = "没分主题";

    private final KnowledgePointMapper knowledgePointMapper;
    private final KpCodeMapper kpCodeMapper;
    private final ReviewService reviewService;
    private final SkillService skillService;
    private final UserSettingsService settingsService;

    public SkillProgressService(KnowledgePointMapper knowledgePointMapper, KpCodeMapper kpCodeMapper,
                                ReviewService reviewService, SkillService skillService,
                                UserSettingsService settingsService) {
        this.knowledgePointMapper = knowledgePointMapper;
        this.kpCodeMapper = kpCodeMapper;
        this.reviewService = reviewService;
        this.skillService = skillService;
        this.settingsService = settingsService;
    }

    /** 一个知识点，和它的技能（取值见 {@link SkillValue}）、状态 */
    record Row(KnowledgePoint kp, String skill, SkillStatus status) {
    }

    /** 技能页：汇总、分三档的技能、项目经历、其他、不考虑的技能 */
    public SkillOverview overview(long userId) {
        List<Row> rows = rows(userId);
        Map<String, List<Row>> bySkill = rows.stream().collect(Collectors.groupingBy(Row::skill));
        Set<String> ignored = settingsService.ignoredSkills(userId);
        List<Skill> skills = skillService.graph().skills();

        int skillCount = (int) skills.stream()
                .filter(skill -> skillRow(skill, bySkill).progress().total() > 0)
                .count();
        List<SkillOverview.TierGroup> tiers = Arrays.stream(Tier.values())
                .map(tier -> new SkillOverview.TierGroup(tier, skills.stream()
                        .filter(skill -> skill.tier() == tier && !ignored.contains(skill.slug()))
                        .map(skill -> skillRow(skill, bySkill))
                        .toList()))
                .toList();
        return new SkillOverview(skillService.graph().name(), progress(rows), skillCount, tiers,
                new SkillOverview.SkillRow(SkillService.PROJECT, PROJECT_NAME, null,
                        progress(bySkill.getOrDefault(SkillService.PROJECT, List.of()))),
                new SkillOverview.SkillRow(SkillValue.OTHER, OTHER_NAME, null,
                        progress(bySkill.getOrDefault(SkillValue.OTHER, List.of()))),
                skills.stream()
                        .filter(skill -> ignored.contains(skill.slug()))
                        .map(skill -> skillRow(skill, bySkill))
                        .toList());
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
        List<Row> rows = rows(userId).stream()
                .filter(row -> row.skill().equals(slug))
                // 稳定排序：同一层保持取出时的学习顺序
                .sorted(Comparator.comparing(row -> row.kp().getType().depth()))
                .toList();
        return skillService.find(slug)
                .map(skill -> new SkillDetail(slug, skill.name(), skill.domain(), skill.tier(), skill.description(),
                        settingsService.ignoredSkills(userId).contains(slug), progress(rows), topicSections(skill, rows)))
                .orElseGet(() -> new SkillDetail(slug, SkillService.PROJECT.equals(slug) ? PROJECT_NAME : OTHER_NAME,
                        null, null, null, false, progress(rows),
                        rows.isEmpty() ? List.of() : List.of(section(null, null, null, rows))));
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
                        KnowledgePoint::getTopicSlug, KnowledgePoint::getTopicSource)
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

    private static SkillOverview.SkillRow skillRow(Skill skill, Map<String, List<Row>> bySkill) {
        return new SkillOverview.SkillRow(skill.slug(), skill.name(), skill.domain(),
                progress(bySkill.getOrDefault(skill.slug(), List.of())));
    }

    /** 每个主题一节，没有题的也在；分不出主题的和还没分的合成最后一节，没有就不加 */
    private List<SkillDetail.Section> topicSections(Skill skill, List<Row> rows) {
        Map<String, List<Row>> byTopic = rows.stream().collect(Collectors.groupingBy(row -> {
            String topic = TopicValue.of(row.kp(), skillService);
            return SkillValue.UNCLASSIFIED.equals(topic) ? TopicValue.NONE : topic;
        }));
        List<SkillDetail.Section> sections = new ArrayList<>();
        for (Topic topic : skill.topics()) {
            sections.add(section(topic.slug(), topic.name(), topic.description(),
                    byTopic.getOrDefault(topic.slug(), List.of())));
        }
        if (byTopic.containsKey(TopicValue.NONE)) {
            sections.add(section(TopicValue.NONE, NO_TOPIC_NAME, null, byTopic.get(TopicValue.NONE)));
        }
        return sections;
    }

    private static SkillDetail.Section section(String slug, String name, String description, List<Row> rows) {
        return new SkillDetail.Section(slug, name, description, progress(rows), rows.stream()
                .map(row -> new SkillDetail.Item(row.kp().getId(), row.kp().getTitle(), row.kp().getType(), row.status()))
                .toList());
    }

    static SkillProgress progress(List<Row> rows) {
        return SkillProgress.of(rows.stream().map(Row::status).toList());
    }
}
