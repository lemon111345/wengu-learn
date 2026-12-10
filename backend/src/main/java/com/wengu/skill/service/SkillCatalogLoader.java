package com.wengu.skill.service;

import com.wengu.skill.dto.Skill;
import com.wengu.skill.dto.SkillGraph;
import com.wengu.skill.dto.Tier;
import com.wengu.skill.dto.Topic;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 读官方内容的 YAML，检查格式，组装成 {@link SkillGraph}（决策 049 第 7 节、决策 056）。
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

    /** 知识库筛选和修改技能时用到的特殊取值，官方技能不能用（决策 049 第 5 节） */
    static final Set<String> RESERVED = Set.of(SkillService.PROJECT, "other", "unclassified");

    static final String OVERVIEW_NAME = "总览";

    static final int MIN_TOPICS = 3;

    static final int MAX_TOPICS = 8;

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    // 下面四个是文件的结构，只在读文件时用；对外的是 dto 里的 Skill 和 SkillGraph

    record GraphFile(String slug, String name, List<DomainEntry> domains) {
    }

    record DomainEntry(String name, List<SkillRef> skills) {
    }

    record SkillRef(String slug, Tier tier) {
    }

    record SkillFile(String slug, String name, String description, List<Topic> topics) {
    }

    private SkillCatalogLoader() {
    }

    /**
     * @param location 内容目录，以 / 结尾，如 classpath:content/；测试时用 file: 指向临时目录
     * @throws IllegalStateException 文件读不了或内容有问题，消息里列出全部问题
     */
    static SkillGraph load(String location) {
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
        Set<String> inGraph = new HashSet<>();
        checkGraph(graph, problems);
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
                skills.add(new Skill(file.slug(), file.name(), domain.name(), ref.tier(), file.description(),
                        List.copyOf(nullToEmpty(file.topics()))));
            }
        }
        for (String slug : files.keySet()) {
            if (!inGraph.contains(slug)) {
                problems.add("skills/" + slug + ".yml 不在图谱里");
            }
        }

        if (!problems.isEmpty()) {
            throw new IllegalStateException("官方内容有问题：\n- " + String.join("\n- ", problems));
        }
        return new SkillGraph(graph.slug(), graph.name(), List.copyOf(skills));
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
