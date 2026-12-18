package com.wengu.skill.service;

import com.wengu.skill.dto.Depth;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.dto.SkillGraph;
import com.wengu.skill.dto.Template;
import com.wengu.skill.dto.TemplateSource;
import com.wengu.skill.dto.TemplateStatus;
import com.wengu.skill.dto.Tier;
import com.wengu.skill.dto.Topic;
import com.wengu.skill.dto.TopicLink;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 读官方内容的 YAML，检查格式，组装成 {@link SkillGraph} 和官方题（决策 049 第 7 节、决策 056、061）。
 * <p>
 * 先用 SnakeYAML 解析成 Map，再用 Jackson 转成 record：SnakeYAML 只会映射到带 setter 的 JavaBean，不支持 record。
 * 转换时不认识的字段直接报错，免得把字段名写错了却悄悄地没生效。
 * <p>
 * 内容有任何问题都抛异常，让应用启动失败：内容随代码一起发布，有问题应该在测试和启动时就发现，而不是运行中才出错。
 * 所有问题一次列出来，改内容的人不用一个一个地试。
 */
final class SkillCatalogLoader {

    /** 这一版只有一张图谱 */
    static final String GRAPH_FILE = "graphs/java-backend.yml";

    static final String SKILL_FILES = "skills/*.yml";

    /** 小写字母和数字，用连字符分隔，如 java-basics */
    private static final Pattern SLUG = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");

    /**
     * 官方技能不能用的 slug：知识库筛选和修改技能时的特殊取值（决策 049 第 5 节）；
     * map 是技能图的接口 /api/skills/map，和技能详情 /api/skills/{slug} 同一层（决策 060）；
     * updates 是“官方题有更新”的页面 /skills/updates（决策 064）；bank 是题库页的接口 /api/skills/bank（决策 065）
     */
    static final Set<String> RESERVED = Set.of(SkillService.PROJECT, "other", "unclassified", "map", "updates", "bank");

    static final String OVERVIEW_NAME = "总览";

    static final int MIN_TOPICS = 3;

    static final int MAX_TOPICS = 8;

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    // 下面几个是文件的结构，只在读文件时用；对外的是 dto 里的 Skill 和 SkillGraph

    record GraphFile(String slug, String name, List<DomainEntry> domains, List<LinkEntry> links) {
    }

    record DomainEntry(String name, List<SkillRef> skills) {
    }

    /** parent、column 见 {@link SkillTree} */
    record SkillRef(String slug, Tier tier, String parent, Integer column) {
    }

    record LinkEntry(List<String> between, String why) {
    }

    record SkillFile(String slug, String name, String description, List<Topic> topics,
                     List<TemplateEntry> templates) {
    }

    /** 官方题在文件里的样子，字段的意思见 {@link Template} */
    record TemplateEntry(String slug, Integer version, TemplateStatus status, Depth depth, String topic, String type,
                         String title, String summary, List<TemplateSource> sources, List<String> changes) {
    }

    /**
     * 读出来的全部内容
     *
     * @param templates 全部官方题，包括草稿：技能按图谱里的顺序，技能内按文件里的顺序。草稿给不给人看由 SkillService 决定
     */
    record Catalog(SkillGraph graph, List<Template> templates) {
    }

    private SkillCatalogLoader() {
    }

    /**
     * @param location 内容目录，以 / 结尾，如 classpath:content/；测试时用 file: 指向临时目录
     * @throws IllegalStateException 文件读不了或内容有问题，消息里列出全部问题
     */
    static Catalog load(String location) {
        ResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        GraphFile graph = read(resolver.getResource(location + GRAPH_FILE), GraphFile.class);

        Map<String, SkillFile> files = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        Resource[] resources;
        try {
            resources = resolver.getResources(location + SKILL_FILES);
        } catch (IOException e) {
            throw new IllegalStateException("读不了技能目录：" + location + SKILL_FILES, e);
        }
        for (Resource resource : resources) {
            String fileName = resource.getFilename();
            SkillFile file = read(resource, SkillFile.class);
            String expected = fileName == null ? null : fileName.substring(0, fileName.length() - ".yml".length());
            if (file.slug() == null || !file.slug().equals(expected)) {
                problems.add(fileName + "：slug 要和文件名一致，现在是 " + file.slug());
                continue;
            }
            checkSkillFile(file, problems);
            files.put(file.slug(), file);
        }

        List<Skill> skills = new ArrayList<>();
        List<Template> templates = new ArrayList<>();
        Set<String> inGraph = new HashSet<>();
        checkGraph(graph, problems);
        Map<String, SkillTree.Position> positions = SkillTree.layout(distinctRefs(graph), problems);
        for (DomainEntry domain : nullToEmpty(graph.domains())) {
            for (SkillRef ref : nullToEmpty(domain.skills())) {
                if (ref.slug() == null || !inGraph.add(ref.slug())) {
                    continue; // 重复和缺 slug 已经在 checkGraph 里记下了
                }
                SkillFile file = files.get(ref.slug());
                if (file == null) {
                    problems.add("图谱里的技能 " + ref.slug() + " 没有对应的文件 skills/" + ref.slug() + ".yml");
                    continue;
                }
                // 算不出位置时 problems 里已经有原因，最后会报错，这里只是让检查能继续往下走
                SkillTree.Position position = positions.getOrDefault(ref.slug(), new SkillTree.Position(0, 0));
                skills.add(new Skill(file.slug(), file.name(), domain.name(), ref.tier(), file.description(),
                        List.copyOf(nullToEmpty(file.topics())), ref.parent(), position.column(), position.row()));
                templates.addAll(templates(file));
            }
        }
        for (String slug : files.keySet()) {
            if (!inGraph.contains(slug)) {
                problems.add("skills/" + slug + ".yml 不在图谱里");
            }
        }
        List<TopicLink> links = links(graph, skills, problems);
        checkTemplateSlugs(templates, problems);

        if (!problems.isEmpty()) {
            throw new IllegalStateException("官方内容有问题：\n- " + String.join("\n- ", problems));
        }
        return new Catalog(new SkillGraph(graph.slug(), graph.name(), List.copyOf(skills), links), List.copyOf(templates));
    }

    /** 格式已经在 checkSkillFile 里查过了，有问题的最后会报错，这里只管转换 */
    private static List<Template> templates(SkillFile file) {
        return nullToEmpty(file.templates()).stream()
                .map(t -> new Template(file.slug(), t.slug(), t.version() == null ? 0 : t.version(), t.status(),
                        t.depth(), t.topic(), t.type(), t.title(), t.summary(), List.copyOf(nullToEmpty(t.sources())),
                        List.copyOf(nullToEmpty(t.changes()))))
                .toList();
    }

    /** 官方题的 slug 在所有技能里都不能重复：用户的知识点只记 slug，不记技能 */
    private static void checkTemplateSlugs(List<Template> templates, List<String> problems) {
        Set<String> seen = new HashSet<>();
        for (Template template : templates) {
            if (template.slug() != null && !seen.add(template.slug())) {
                problems.add("官方题 " + template.slug() + " 重复了");
            }
        }
    }

    private static <T> T read(Resource resource, Class<T> type) {
        String name = resource.getFilename();
        Object parsed;
        try (InputStream in = resource.getInputStream()) {
            // SafeConstructor 只构造 Map、List、字符串这些基本类型，不会按 YAML 里的标签去实例化任意的类
            parsed = new Yaml(new SafeConstructor(new LoaderOptions())).load(in);
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("读不了 " + name + "：" + e.getMessage(), e);
        }
        if (parsed == null) {
            throw new IllegalStateException(name + " 是空的");
        }
        try {
            return MAPPER.convertValue(parsed, type);
        } catch (RuntimeException e) {
            throw new IllegalStateException(name + " 的格式不对：" + e.getMessage(), e);
        }
    }

    private static void checkGraph(GraphFile graph, List<String> problems) {
        checkSlug("图谱", graph.slug(), problems);
        if (isBlank(graph.name())) {
            problems.add("图谱缺少 name");
        }
        if (nullToEmpty(graph.domains()).isEmpty()) {
            problems.add("图谱里没有领域");
        }
        Set<String> seen = new HashSet<>();
        for (DomainEntry domain : nullToEmpty(graph.domains())) {
            if (isBlank(domain.name())) {
                problems.add("图谱里有领域缺少 name");
            }
            if (nullToEmpty(domain.skills()).isEmpty()) {
                problems.add("领域 " + domain.name() + " 下没有技能");
            }
            for (SkillRef ref : nullToEmpty(domain.skills())) {
                checkSlug("图谱里的技能", ref.slug(), problems);
                if (ref.slug() != null && !seen.add(ref.slug())) {
                    problems.add("技能 " + ref.slug() + " 在图谱里出现了不止一次");
                }
                if (ref.tier() == null) {
                    problems.add("技能 " + ref.slug() + " 缺少 tier");
                }
            }
        }
    }

    /** 算位置用的技能列表：去掉缺 slug 的和重复的，这些 checkGraph 已经记下了 */
    private static List<SkillRef> distinctRefs(GraphFile graph) {
        Map<String, SkillRef> refs = new LinkedHashMap<>();
        for (DomainEntry domain : nullToEmpty(graph.domains())) {
            for (SkillRef ref : nullToEmpty(domain.skills())) {
                if (ref.slug() != null) {
                    refs.putIfAbsent(ref.slug(), ref);
                }
            }
        }
        return List.copyOf(refs.values());
    }

    /** 相通的地方：两头都要是图谱里的主题、不在同一个技能下、同一对只写一次、写了理由 */
    private static List<TopicLink> links(GraphFile graph, List<Skill> skills, List<String> problems) {
        Map<String, String> skillOfTopic = new HashMap<>();
        for (Skill skill : skills) {
            skill.topics().forEach(topic -> skillOfTopic.put(topic.slug(), skill.slug()));
        }
        List<TopicLink> links = new ArrayList<>();
        Set<Set<String>> seen = new HashSet<>();
        for (LinkEntry link : nullToEmpty(graph.links())) {
            List<String> between = nullToEmpty(link.between());
            if (between.size() != 2 || between.contains(null)) {
                problems.add("links 里的 between 要写两个主题，现在是 " + between);
                continue;
            }
            String from = between.getFirst();
            String to = between.getLast();
            String where = "links 里的 " + from + " 和 " + to;
            List<String> missing = between.stream().filter(topic -> !skillOfTopic.containsKey(topic)).toList();
            if (!missing.isEmpty()) {
                missing.forEach(topic -> problems.add(where + "：没有主题 " + topic));
            } else if (skillOfTopic.get(from).equals(skillOfTopic.get(to))) {
                problems.add(where + " 在同一个技能下，只写不同技能之间的");
            } else if (!seen.add(Set.of(from, to))) {
                problems.add(where + " 写了不止一次");
            }
            if (isBlank(link.why())) {
                problems.add(where + " 缺少 why");
            }
            links.add(new TopicLink(from, to, link.why()));
        }
        return List.copyOf(links);
    }

    private static void checkSkillFile(SkillFile file, List<String> problems) {
        String where = "skills/" + file.slug() + ".yml";
        checkSlug(where, file.slug(), problems);
        if (isBlank(file.name())) {
            problems.add(where + " 缺少 name");
        }
        if (isBlank(file.description())) {
            problems.add(where + " 缺少 description");
        }
        List<Topic> topics = nullToEmpty(file.topics());
        if (topics.size() < MIN_TOPICS || topics.size() > MAX_TOPICS) {
            problems.add(where + " 有 " + topics.size() + " 个主题，要在 " + MIN_TOPICS + "～" + MAX_TOPICS + " 个之间");
        }
        if (!topics.isEmpty()) {
            Topic first = topics.getFirst();
            if (!(file.slug() + ".overview").equals(first.slug()) || !OVERVIEW_NAME.equals(first.name())) {
                problems.add(where + " 的第一个主题要是“总览”（slug 为 " + file.slug() + ".overview）");
            }
        }
        Set<String> seen = new HashSet<>();
        for (Topic topic : topics) {
            String prefix = file.slug() + ".";
            if (topic.slug() == null || !topic.slug().startsWith(prefix)
                    || !SLUG.matcher(topic.slug().substring(prefix.length())).matches()) {
                problems.add(where + " 的主题 slug 要写成 " + prefix + "xxx，现在是 " + topic.slug());
            } else if (!seen.add(topic.slug())) {
                problems.add(where + " 的主题 " + topic.slug() + " 重复了");
            }
            if (isBlank(topic.name()) || isBlank(topic.description())) {
                problems.add(where + " 的主题 " + topic.slug() + " 缺少 name 或 description");
            }
        }
        for (TemplateEntry template : nullToEmpty(file.templates())) {
            checkTemplate(where, file.slug(), seen, template, problems);
        }
    }

    /**
     * 一道官方题的格式（决策 061 第 2 节）
     *
     * @param topics 这个技能的主题 slug
     */
    private static void checkTemplate(String where, String skill, Set<String> topics, TemplateEntry template,
                                      List<String> problems) {
        String prefix = skill + ".";
        String slug = template.slug();
        if (slug == null || !slug.startsWith(prefix) || !SLUG.matcher(slug.substring(prefix.length())).matches()) {
            problems.add(where + " 的官方题 slug 要写成 " + prefix + "xxx，现在是 " + slug);
        } else if (topics.contains(slug)) {
            problems.add(where + " 的官方题 " + slug + " 和主题重名了");
        }
        String what = where + " 的官方题 " + slug;
        if (template.version() == null || template.version() < 1) {
            problems.add(what + " 的 version 要从 1 开始，现在是 " + template.version());
        } else {
            List<String> changes = nullToEmpty(template.changes());
            if (changes.size() != template.version() - 1 || changes.stream().anyMatch(SkillCatalogLoader::isBlank)) {
                problems.add(what + " 从第 2 版起，每版要在 changes 里写一句改了什么：version 是 " + template.version()
                        + "，应该有 " + (template.version() - 1) + " 句");
            }
        }
        if (template.status() == null) {
            problems.add(what + " 缺少 status");
        }
        if (template.depth() == null) {
            problems.add(what + " 缺少 depth");
        }
        if (template.topic() == null || !topics.contains(template.topic())) {
            problems.add(what + " 的 topic 要是这个技能的主题，现在是 " + template.topic());
        }
        if (!SkillService.TEMPLATE_TYPES.contains(template.type())) {
            problems.add(what + " 的 type 要是 " + SkillService.TEMPLATE_TYPES + " 之一，现在是 " + template.type());
        }
        if (isBlank(template.title()) || isBlank(template.summary())) {
            problems.add(what + " 缺少 title 或 summary");
        }
        List<TemplateSource> sources = nullToEmpty(template.sources());
        if (sources.isEmpty()) {
            problems.add(what + " 至少要写一个出处 sources");
        }
        for (TemplateSource source : sources) {
            if (isBlank(source.name())) {
                problems.add(what + " 有出处缺少 name");
            }
            if (source.url() != null && !source.url().startsWith("https://") && !source.url().startsWith("http://")) {
                problems.add(what + " 的出处网址要以 http:// 或 https:// 开头，现在是 " + source.url());
            }
        }
    }

    private static void checkSlug(String where, String slug, List<String> problems) {
        if (slug == null || !SLUG.matcher(slug).matches()) {
            problems.add(where + " 的 slug 只能用小写字母、数字和连字符，现在是 " + slug);
        } else if (RESERVED.contains(slug)) {
            problems.add(where + " 的 slug 不能用保留字 " + slug);
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}
