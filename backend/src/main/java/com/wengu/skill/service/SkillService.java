package com.wengu.skill.service;

import com.wengu.skill.dto.Skill;
import com.wengu.skill.dto.SkillGraph;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 官方技能的查询（决策 049 第 7、10 节）。启动时读一次 resources/content/，之后只读内存，内容有问题时启动失败。
 */
@Service
public class SkillService {

    /**
     * 项目经历（决策 049 第 1 节）：来自源码的知识点和个人经历题按规则归到这里。它不在图谱里，没有档位、主题和官方题，
     * 但知识点的 skill_slug 可以是它，所以 slug 由这里定义，官方技能不能占用。
     */
    public static final String PROJECT = "project";

    static final String CONTENT_LOCATION = "classpath:content/";

    private final SkillGraph graph;

    private final Map<String, Skill> bySlug;

    public SkillService() {
        this(SkillCatalogLoader.load(CONTENT_LOCATION));
    }

    /** 测试用：直接给一张图谱 */
    SkillService(SkillGraph graph) {
        this.graph = graph;
        this.bySlug = graph.skills().stream().collect(Collectors.toUnmodifiableMap(Skill::slug, Function.identity()));
    }

    /** 唯一的一张图谱，技能按图谱文件里的顺序 */
    public SkillGraph graph() {
        return graph;
    }

    /** 官方技能；项目经历、其他不算 */
    public Optional<Skill> find(String slug) {
        return Optional.ofNullable(slug == null ? null : bySlug.get(slug));
    }

    /** 是不是官方技能；项目经历、其他不算 */
    public boolean exists(String slug) {
        return find(slug).isPresent();
    }
}
