package com.wengu.knowledge.service;

import com.wengu.knowledge.dto.SkillMap;
import com.wengu.knowledge.dto.SkillStatus;
import com.wengu.knowledge.dto.TopicState;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.entity.SkillSource;
import com.wengu.knowledge.entity.TopicSource;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.service.SkillService;
import com.wengu.user.service.UserSettingsService;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.wengu.knowledge.dto.SkillStatus.DIMMED;
import static com.wengu.knowledge.dto.SkillStatus.KNOWN;
import static com.wengu.knowledge.dto.SkillStatus.LEARNED;
import static com.wengu.knowledge.dto.SkillStatus.NEW;
import static com.wengu.knowledge.dto.SkillStatus.RECORD_ONLY;
import static com.wengu.knowledge.dto.SkillStatus.SOLID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 技能图的点亮、连通和快点亮了（#141，决策 060）。图谱用正式的那一张；
 * 知识点的归属和状态由 SkillProgressServiceTest 测，这里直接给。
 */
class SkillMapServiceTest {

    private static final long USER_ID = 1L;

    private final SkillService skillService = new SkillService();
    private final SkillProgressService progressService = mock(SkillProgressService.class);
    private final UserSettingsService settingsService = mock(UserSettingsService.class);
    private final SkillMapService skillMapService =
            new SkillMapService(progressService, skillService, settingsService);

    private final List<SkillProgressService.Row> rows = new ArrayList<>();

    /** 在一个主题下加几道题；topic 为 null 表示没分主题 */
    private void add(String skill, String topic, SkillStatus... statuses) {
        for (SkillStatus status : statuses) {
            KnowledgePoint kp = new KnowledgePoint();
            kp.setSkillSlug(skill);
            kp.setSkillSource(SkillSource.AI);
            kp.setTopicSlug(topic);
            kp.setTopicSource(TopicSource.AI);
            rows.add(new SkillProgressService.Row(kp, skill, status));
        }
    }

    private SkillMap map(String... ignored) {
        when(progressService.rows(USER_ID)).thenReturn(rows);
        when(settingsService.ignoredSkills(USER_ID)).thenReturn(Set.of(ignored));
        return skillMapService.map(USER_ID);
    }

    private static SkillMap.Node node(SkillMap map, String slug) {
        return map.nodes().stream().filter(node -> node.slug().equals(slug)).findFirst().orElseThrow();
    }

    private static TopicState state(SkillMap map, String skill, String topic) {
        return node(map, skill).topics().stream().filter(t -> topic.equals(t.slug())).findFirst().orElseThrow().state();
    }

    private static SkillMap.Link link(SkillMap map, String from, String to) {
        return map.links().stream().filter(link -> link.from().slug().equals(from) && link.to().slug().equals(to))
                .findFirst().orElseThrow();
    }

    @Test
    void 什么都没有时也画出全部技能_项目经历在第一行最右边() {
        SkillMap map = map();

        assertThat(map.graphName()).isEqualTo(skillService.graph().name());
        assertThat(map.other().total()).isZero();
        assertThat(map.nodes()).hasSize(skillService.graph().skills().size() + 1);
        assertThat(map.nodes()).extracting(SkillMap.Node::slug).startsWith("java-basics").endsWith(SkillService.PROJECT);
        assertThat(map.nodes()).allSatisfy(node -> {
            assertThat(node.lit()).isFalse();
            assertThat(node.connected()).isFalse();
            assertThat(node.topics()).extracting(SkillMap.TopicNode::state).containsOnly(TopicState.EMPTY);
        });
        SkillMap.Node project = map.nodes().getLast();
        assertThat(project.row()).isZero();
        assertThat(project.column())
                .isGreaterThan(skillService.graph().skills().stream().mapToDouble(Skill::column).max().orElseThrow());
        assertThat(map.litTopics()).isZero();
        assertThat(map.topicCount()).isZero();
        assertThat(map.nearlyLit()).isEmpty();
        assertThat(map.links()).hasSameSizeAs(skillService.graph().links());
    }

    @Test
    void 有题的主题全点亮_技能才点亮() {
        add("redis", "redis.overview", LEARNED);
        add("redis", "redis.persistence", SOLID, SOLID);
        add("mysql", "mysql.index", LEARNED);
        add("mysql", "mysql.locks", LEARNED, NEW);
        add("docker", "docker.overview", LEARNED, DIMMED);

        SkillMap map = map();

        assertThat(state(map, "redis", "redis.overview")).isEqualTo(TopicState.LIT);
        assertThat(state(map, "redis", "redis.persistence")).isEqualTo(TopicState.SOLID);
        assertThat(node(map, "redis").lit()).isTrue();
        assertThat(node(map, "mysql").lit()).isFalse();
        // 变暗的要复习了才恢复
        assertThat(node(map, "docker").lit()).isFalse();
        assertThat(map.litTopics()).isEqualTo(3);
        assertThat(map.topicCount()).isEqualTo(5);
        assertThat(map.progress().total()).isEqualTo(8);
    }

    @Test
    void 没分主题的题只算在技能的数量里_不影响点亮() {
        add("redis", "redis.overview", LEARNED);
        add("redis", null, NEW);
        add("redis", "redis.overview", RECORD_ONLY);

        SkillMap.Node redis = node(map(), "redis");

        assertThat(redis.progress().total()).isEqualTo(2);
        assertThat(redis.topics()).hasSameSizeAs(skillService.find("redis").orElseThrow().topics());
        assertThat(redis.lit()).isTrue();
    }

    @Test
    void 主干的线_两头都至少点亮一个主题才亮() {
        add("data-structures", "data-structures.trees", KNOWN);
        add("redis", "redis.overview", LEARNED);
        add("redis", "redis.persistence", NEW);
        add("mysql", "mysql.index", NEW);
        add("distributed", "distributed.overview", LEARNED);

        SkillMap map = map();

        assertThat(node(map, "redis").parent()).isEqualTo("data-structures");
        assertThat(node(map, "redis").connected()).isTrue();
        assertThat(node(map, "distributed").connected()).isTrue();
        assertThat(node(map, "mysql").connected()).isFalse();
        // 没有上级
        assertThat(node(map, "data-structures").connected()).isFalse();
    }

    @Test
    void 相通的线_两个主题都点亮才连通_看的是主题不是技能() {
        add("data-structures", "data-structures.trees", LEARNED);
        add("mysql", "mysql.index", LEARNED);
        add("mysql", "mysql.transaction", LEARNED);
        add("spring", "spring.transaction", LEARNED, NEW);

        SkillMap map = map();

        SkillMap.Link index = link(map, "data-structures.trees", "mysql.index");
        assertThat(index.connected()).isTrue();
        assertThat(index.from()).isEqualTo(
                new SkillMap.TopicRef("data-structures", "数据结构", "data-structures.trees", "树"));
        assertThat(index.why()).contains("B+ 树");
        assertThat(link(map, "mysql.transaction", "spring.transaction").connected()).isFalse();
    }

    @Test
    void 快点亮了_差得少的在前_一样多时学得多的在前_最多四个() {
        add("redis", "redis.overview", LEARNED, NEW, NEW);
        add("mysql", "mysql.index", LEARNED, NEW);
        add("mysql", "mysql.transaction", LEARNED, LEARNED, DIMMED, NEW);
        add("jvm", "jvm.memory", LEARNED, NEW, NEW, NEW);
        add("spring", "spring.aop", LEARNED, NEW, NEW, NEW, NEW);
        add("spring", "spring.mvc", NEW); // 一道都没学，不算快点亮
        add("docker", "docker.overview", LEARNED, NEW); // 不考虑的

        SkillMap map = map("docker");

        assertThat(map.nearlyLit()).extracting(near -> near.topic().slug(), SkillMap.NearlyLit::remaining)
                .containsExactly(tuple("mysql.transaction", 1), tuple("mysql.index", 1),
                        tuple("redis.overview", 2), tuple("jvm.memory", 3));
    }

    @Test
    void 不考虑的技能留在原位_不算进点亮的数量() {
        add("linux", "linux.overview", LEARNED);
        add("docker", "docker.overview", LEARNED);

        SkillMap map = map("linux");

        assertThat(node(map, "linux").ignored()).isTrue();
        assertThat(node(map, "docker").parent()).isEqualTo("linux");
        assertThat(node(map, "docker").connected()).isTrue();
        assertThat(map.litTopics()).isEqualTo(1);
        assertThat(map.topicCount()).isEqualTo(1);
        // 汇总和技能列表一样，包括不考虑的
        assertThat(map.progress().total()).isEqualTo(2);
    }

    @Test
    void 项目经历整块当成一段_不算进主题数() {
        add(SkillService.PROJECT, null, LEARNED, SOLID);

        SkillMap map = map();

        SkillMap.Node project = node(map, SkillService.PROJECT);
        assertThat(project.name()).isEqualTo("项目经历");
        assertThat(project.topics()).singleElement().satisfies(topic -> {
            assertThat(topic.slug()).isNull();
            assertThat(topic.state()).isEqualTo(TopicState.LIT);
        });
        assertThat(project.lit()).isTrue();
        assertThat(map.topicCount()).isZero();
        assertThat(map.progress().total()).isEqualTo(2);
    }

    @Test
    void 其他只给数量_图上没有位置() {
        add(SkillValue.OTHER, null, LEARNED, NEW);

        SkillMap map = map();

        assertThat(map.other().total()).isEqualTo(2);
        assertThat(map.nodes()).extracting(SkillMap.Node::slug).doesNotContain(SkillValue.OTHER);
        assertThat(map.progress().total()).isEqualTo(2);
    }
}
