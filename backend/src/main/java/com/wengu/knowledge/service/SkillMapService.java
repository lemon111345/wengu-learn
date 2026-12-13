package com.wengu.knowledge.service;

import com.wengu.knowledge.dto.SkillMap;
import com.wengu.knowledge.dto.SkillProgress;
import com.wengu.knowledge.dto.SkillStatus;
import com.wengu.knowledge.dto.TopicState;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.dto.SkillGraph;
import com.wengu.skill.service.SkillService;
import com.wengu.user.service.UserSettingsService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 技能图（#141，决策 060）：把官方图谱的位置、连线和用户的学习情况合在一起，判断哪些点亮了。
 * 知识点和状态用 {@link SkillProgressService} 取出来的那一份，和技能列表的数量一致。
 */
@Service
public class SkillMapService {

    /** “快点亮了”最多列几个 */
    static final int NEARLY_LIT_LIMIT = 4;

    private final SkillProgressService skillProgressService;
    private final SkillService skillService;
    private final UserSettingsService settingsService;

    public SkillMapService(SkillProgressService skillProgressService, SkillService skillService,
                           UserSettingsService settingsService) {
        this.skillProgressService = skillProgressService;
        this.skillService = skillService;
        this.settingsService = settingsService;
    }

    public SkillMap map(long userId) {
        SkillGraph graph = skillService.graph();
        Set<String> ignored = settingsService.ignoredSkills(userId);
        List<SkillProgressService.Row> rows = skillProgressService.rows(userId);
        Map<String, List<SkillProgressService.Row>> bySkill = rows.stream()
                .collect(Collectors.groupingBy(SkillProgressService.Row::skill));

        // 先算完每个技能的主题：判断和上级的线、相通的线都要看另一头
        Map<String, List<SkillMap.TopicNode>> topics = new LinkedHashMap<>();
        Map<String, SkillMap.TopicRef> refs = new HashMap<>();
        Map<String, TopicState> states = new HashMap<>();
        for (Skill skill : graph.skills()) {
            List<SkillMap.TopicNode> nodes = topicNodes(skill, bySkill.getOrDefault(skill.slug(), List.of()));
            topics.put(skill.slug(), nodes);
            for (SkillMap.TopicNode node : nodes) {
                refs.put(node.slug(), new SkillMap.TopicRef(skill.slug(), skill.name(), node.slug(), node.name()));
                states.put(node.slug(), node.state());
            }
        }

        List<SkillMap.Node> nodes = new ArrayList<>();
        for (Skill skill : graph.skills()) {
            List<SkillMap.TopicNode> own = topics.get(skill.slug());
            boolean connected = skill.parent() != null && anyLit(own) && anyLit(topics.get(skill.parent()));
            nodes.add(new SkillMap.Node(skill.slug(), skill.name(), skill.parent(), skill.column(), skill.row(),
                    ignored.contains(skill.slug()),
                    SkillProgressService.progress(bySkill.getOrDefault(skill.slug(), List.of())),
                    allLit(own), connected, own));
        }
        nodes.add(projectNode(graph, bySkill.getOrDefault(SkillService.PROJECT, List.of())));

        List<SkillMap.Link> links = graph.links().stream()
                .map(link -> new SkillMap.Link(refs.get(link.from()), refs.get(link.to()), link.why(),
                        states.get(link.from()).lit() && states.get(link.to()).lit()))
                .toList();

        List<SkillMap.TopicNode> considered = topics.entrySet().stream()
                .filter(entry -> !ignored.contains(entry.getKey()))
                .flatMap(entry -> entry.getValue().stream())
                .filter(topic -> topic.state() != TopicState.EMPTY)
                .toList();
        int litTopics = (int) considered.stream().filter(topic -> topic.state().lit()).count();
        List<SkillMap.NearlyLit> nearlyLit = considered.stream()
                .filter(topic -> topic.state() == TopicState.PARTIAL)
                // 差得一样多时，学得多的在前；再一样就按图谱的顺序（稳定排序）
                .sorted(Comparator.<SkillMap.TopicNode>comparingInt(topic -> remaining(topic.progress()))
                        .thenComparing(topic -> topic.progress().total(), Comparator.reverseOrder()))
                .limit(NEARLY_LIT_LIMIT)
                .map(topic -> new SkillMap.NearlyLit(refs.get(topic.slug()), remaining(topic.progress())))
                .toList();

        return new SkillMap(graph.name(), SkillProgressService.progress(rows), litTopics, considered.size(), nodes,
                SkillProgressService.progress(bySkill.getOrDefault(SkillValue.OTHER, List.of())), links, nearlyLit);
    }

    /** 每个主题一段，没有题的也在；没分主题的题不属于任何一段，只算在技能的数量里 */
    private List<SkillMap.TopicNode> topicNodes(Skill skill, List<SkillProgressService.Row> rows) {
        Map<String, List<SkillProgressService.Row>> byTopic = rows.stream()
                .collect(Collectors.groupingBy(row -> TopicValue.of(row.kp(), skillService)));
        return skill.topics().stream()
                .map(topic -> topicNode(topic.slug(), topic.name(), byTopic.getOrDefault(topic.slug(), List.of())))
                .toList();
    }

    private static SkillMap.TopicNode topicNode(String slug, String name, List<SkillProgressService.Row> rows) {
        SkillProgress progress = SkillProgressService.progress(rows);
        return new SkillMap.TopicNode(slug, name, progress, TopicState.of(progress));
    }

    /** 项目经历不在图谱里，单独放在第一行的最右边；不分主题，整块当成一段 */
    private static SkillMap.Node projectNode(SkillGraph graph, List<SkillProgressService.Row> rows) {
        double lastColumn = graph.skills().stream().mapToDouble(Skill::column).max().orElse(-1);
        List<SkillMap.TopicNode> topics = List.of(topicNode(null, null, rows));
        return new SkillMap.Node(SkillService.PROJECT, SkillProgressService.PROJECT_NAME, null, lastColumn + 1, 0,
                false, topics.getFirst().progress(), allLit(topics), false, topics);
    }

    private static boolean anyLit(List<SkillMap.TopicNode> topics) {
        return topics.stream().anyMatch(topic -> topic.state().lit());
    }

    /** 有题的主题全都点亮了；一道题都没有的不算 */
    private static boolean allLit(List<SkillMap.TopicNode> topics) {
        return anyLit(topics)
                && topics.stream().allMatch(topic -> topic.state().lit() || topic.state() == TopicState.EMPTY);
    }

    private static int remaining(SkillProgress progress) {
        return progress.counts().get(SkillStatus.NEW);
    }
}
