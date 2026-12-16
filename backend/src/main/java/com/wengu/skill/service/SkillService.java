package com.wengu.skill.service;

import com.wengu.skill.dto.Skill;
import com.wengu.skill.dto.SkillGraph;
import com.wengu.skill.dto.Template;
import com.wengu.skill.dto.TemplateStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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

    /**
     * 官方题能用的知识点类型，写的是 knowledge 里 KnowledgePointType 的名称：skill 不依赖 knowledge，所以抄一份，
     * knowledge 的测试核对两边对得上。个人经历每个人都不一样，不做成官方题
     */
    public static final Set<String> TEMPLATE_TYPES =
            Set.of("CONCEPT", "COMPARISON", "MECHANISM", "ENUMERATION", "TROUBLESHOOTING", "SYSTEM_DESIGN");

    static final String CONTENT_LOCATION = "classpath:content/";

    private final SkillGraph graph;

    private final Map<String, Skill> bySlug;

    /** 看得到的官方题，按技能分组，技能内按文件里的顺序 */
    private final Map<String, List<Template>> templatesBySkill;

    private final Map<String, Template> templatesBySlug;

    /** 测试用：读仓库里的内容，不看草稿 */
    public SkillService() {
        this(false);
    }

    /**
     * @param showDrafts 草稿状态的官方题也给人看，作者本地写内容时打开（决策 061 第 2 节）
     */
    @Autowired
    public SkillService(@Value("${wengu.content.show-drafts:false}") boolean showDrafts) {
        this(SkillCatalogLoader.load(CONTENT_LOCATION), showDrafts);
    }

    /** 测试用：直接给一张图谱，没有官方题 */
    SkillService(SkillGraph graph) {
        this(new SkillCatalogLoader.Catalog(graph, List.of()), false);
    }

    SkillService(SkillCatalogLoader.Catalog catalog, boolean showDrafts) {
        this.graph = catalog.graph();
        this.bySlug = graph.skills().stream().collect(Collectors.toUnmodifiableMap(Skill::slug, Function.identity()));
        // 不给人看的草稿直接去掉，后面的查询都不用再判断
        List<Template> visible = catalog.templates().stream()
                .filter(t -> showDrafts || t.status() != TemplateStatus.DRAFT)
                .toList();
        this.templatesBySkill = visible.stream().collect(Collectors.groupingBy(Template::skill,
                Collectors.collectingAndThen(Collectors.toList(), List::copyOf)));
        this.templatesBySlug = visible.stream()
                .collect(Collectors.toUnmodifiableMap(Template::slug, Function.identity()));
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

    /** 一个技能看得到的官方题，按文件里的顺序；没有时为空 */
    public List<Template> templates(String skillSlug) {
        return templatesBySkill.getOrDefault(skillSlug, List.of());
    }

    /** 一个技能看得到的核心题（主问、追问，决策 061 第 1 节），按文件里的顺序；没有时为空 */
    public List<Template> coreTemplates(String skillSlug) {
        return templates(skillSlug).stream().filter(t -> t.depth().core()).toList();
    }

    /** 看得到的官方题；草稿在没打开开关时找不到 */
    public Optional<Template> findTemplate(String slug) {
        return Optional.ofNullable(slug == null ? null : templatesBySlug.get(slug));
    }
}
