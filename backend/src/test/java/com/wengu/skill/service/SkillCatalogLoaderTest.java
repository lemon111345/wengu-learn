package com.wengu.skill.service;

import com.wengu.skill.dto.Depth;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.dto.SkillGraph;
import com.wengu.skill.dto.Template;
import com.wengu.skill.dto.TemplateSource;
import com.wengu.skill.dto.TemplateStatus;
import com.wengu.skill.dto.Tier;
import com.wengu.skill.dto.TopicLink;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * 官方内容的读取和格式检查（#140）。第一个测试读仓库里真实的内容，内容写错了这里就会失败；
 * 其余的在临时目录里写一份最小的内容，每次改坏一处。
 */
class SkillCatalogLoaderTest {

    @TempDir
    Path dir;

    private static final String GRAPH = """
            slug: test-graph
            name: 测试图谱
            domains:
              - name: 存储
                skills:
                  - { slug: redis, tier: REQUIRED, column: 0 }
                  - { slug: mysql, tier: BONUS, column: 1 }
            """;

    private static String skill(String slug, String name) {
        return """
                slug: %1$s
                name: %2$s
                description: %2$s 的说明
                topics:
                  - { slug: %1$s.overview, name: 总览, description: 整体 }
                  - { slug: %1$s.a, name: 主题 A, description: A 的范围 }
                  - { slug: %1$s.b, name: 主题 B, description: B 的范围 }
                """.formatted(slug, name);
    }

    @BeforeEach
    void writeValidContent() throws IOException {
        Files.createDirectories(dir.resolve("graphs"));
        Files.createDirectories(dir.resolve("skills"));
        write("graphs/java-backend.yml", GRAPH);
        write("skills/redis.yml", skill("redis", "Redis"));
        write("skills/mysql.yml", skill("mysql", "MySQL"));
    }

    private void write(String file, String content) throws IOException {
        Files.writeString(dir.resolve(file), content, StandardCharsets.UTF_8);
    }

    private SkillGraph load() {
        return loadCatalog().graph();
    }

    private SkillCatalogLoader.Catalog loadCatalog() {
        return SkillCatalogLoader.load(dir.toUri().toString());
    }

    /** Redis 的技能文件加上官方题 */
    private void writeRedisTemplates(String templates) throws IOException {
        write("skills/redis.yml", skill("redis", "Redis") + "templates:\n" + templates.indent(2));
    }

    private static final String TEMPLATE = """
            - slug: redis.first
              version: 1
              status: REVIEWED
              depth: MAIN
              topic: redis.a
              type: MECHANISM
              title: 第一道题？
              summary: 要点
              sources:
                - { name: 官方文档, url: https://redis.io/docs/ }
            """;

    @Test
    void 仓库里的内容能读出来且格式正确() {
        SkillGraph graph = SkillCatalogLoader.load(SkillService.CONTENT_LOCATION).graph();

        assertThat(graph.name()).isEqualTo("Java 后端（校招 / 实习）");
        assertThat(graph.skills()).hasSize(23);
        assertThat(graph.skills().getFirst().slug()).isEqualTo("java-basics");
        Skill spring = graph.skills().stream().filter(s -> s.slug().equals("spring")).findFirst().orElseThrow();
        assertThat(spring.domain()).isEqualTo("框架");
        assertThat(spring.tier()).isEqualTo(Tier.REQUIRED);
        assertThat(spring.topics().getFirst().name()).isEqualTo("总览");
        assertThat(spring.topics()).extracting("slug").contains("spring.ioc", "spring.boot");
    }

    @Test
    void 仓库里的技能图_上级在下级的正中_每条相通都有理由() {
        SkillGraph graph = SkillCatalogLoader.load(SkillService.CONTENT_LOCATION).graph();

        assertThat(graph.skills()).filteredOn(s -> "java-basics".equals(s.parent()) || s.slug().equals("java-basics")
                        || s.slug().equals("microservices"))
                .extracting(Skill::slug, Skill::column, Skill::row)
                .containsExactlyInAnyOrder(
                        tuple("java-basics", 3.5, 0), tuple("collections", 2.0, 1), tuple("design-patterns", 3.0, 1),
                        tuple("jvm", 4.0, 1), tuple("concurrency", 5.0, 1), tuple("microservices", 3.0, 3));
        assertThat(graph.links()).hasSize(32).allSatisfy(link -> assertThat(link.why()).isNotBlank());
    }

    @Test
    void 按图谱的顺序组装技能_领域和档位来自图谱() {
        SkillGraph graph = load();

        assertThat(graph.slug()).isEqualTo("test-graph");
        assertThat(graph.skills()).extracting(Skill::slug).containsExactly("redis", "mysql");
        Skill mysql = graph.skills().get(1);
        assertThat(mysql.name()).isEqualTo("MySQL");
        assertThat(mysql.domain()).isEqualTo("存储");
        assertThat(mysql.tier()).isEqualTo(Tier.BONUS);
        assertThat(mysql.topics()).extracting("slug").containsExactly("mysql.overview", "mysql.a", "mysql.b");
    }

    @Test
    void 图谱里的技能没有文件时报错() throws IOException {
        Files.delete(dir.resolve("skills/mysql.yml"));

        assertThatThrownBy(this::load).hasMessageContaining("mysql 没有对应的文件");
    }

    @Test
    void 有文件但不在图谱里时报错() throws IOException {
        write("skills/kafka.yml", skill("kafka", "Kafka"));

        assertThatThrownBy(this::load).hasMessageContaining("skills/kafka.yml 不在图谱里");
    }

    @Test
    void 文件名和slug不一致时报错() throws IOException {
        write("skills/mysql.yml", skill("my-sql", "MySQL"));

        assertThatThrownBy(this::load).hasMessageContaining("slug 要和文件名一致");
    }

    @Test
    void 同一个技能在图谱里出现两次时报错() throws IOException {
        write("graphs/java-backend.yml", GRAPH + """
                  - name: 又一个
                    skills:
                      - { slug: redis, tier: COMMON, column: 2 }
                """);

        assertThatThrownBy(this::load).hasMessageContaining("redis 在图谱里出现了不止一次");
    }

    @Test
    void 不能用保留的slug() throws IOException {
        write("graphs/java-backend.yml", GRAPH.replace("slug: mysql", "slug: project"));
        write("skills/project.yml", skill("project", "项目"));
        Files.delete(dir.resolve("skills/mysql.yml"));

        assertThatThrownBy(this::load).hasMessageContaining("不能用保留字 project");
    }

    @Test
    void 第一个主题不是总览时报错() throws IOException {
        write("skills/mysql.yml", skill("mysql", "MySQL").replace("mysql.overview, name: 总览", "mysql.intro, name: 入门"));

        assertThatThrownBy(this::load).hasMessageContaining("第一个主题要是“总览”");
    }

    @Test
    void 主题slug不以技能slug开头时报错() throws IOException {
        write("skills/mysql.yml", skill("mysql", "MySQL").replace("mysql.a,", "redis.a,"));

        assertThatThrownBy(this::load).hasMessageContaining("主题 slug 要写成 mysql.xxx，现在是 redis.a");
    }

    @Test
    void 主题太少时报错() throws IOException {
        write("skills/mysql.yml", skill("mysql", "MySQL").replaceAll("(?m)^.*mysql\\.b.*\\n", ""));

        assertThatThrownBy(this::load).hasMessageContaining("有 2 个主题，要在 3～8 个之间");
    }

    @Test
    void 字段名写错时报错() throws IOException {
        write("skills/mysql.yml", skill("mysql", "MySQL").replace("description: MySQL 的说明", "desc: MySQL 的说明"));

        assertThatThrownBy(this::load).hasMessageContaining("mysql.yml 的格式不对");
    }

    @Test
    void 档位写错时报错() throws IOException {
        write("graphs/java-backend.yml", GRAPH.replace("tier: BONUS", "tier: OPTIONAL"));

        assertThatThrownBy(this::load).hasMessageContaining("java-backend.yml 的格式不对");
    }

    @Test
    void 一次列出全部问题() throws IOException {
        write("skills/redis.yml", skill("redis", "Redis").replace("description: Redis 的说明\n", ""));
        write("skills/kafka.yml", skill("kafka", "Kafka"));

        assertThatThrownBy(this::load)
                .hasMessageContaining("redis.yml 缺少 description")
                .hasMessageContaining("kafka.yml 不在图谱里");
    }

    /** 在图谱里加一个 kafka，上级、列号自己写 */
    private void writeKafka(String fields) throws IOException {
        write("skills/kafka.yml", skill("kafka", "Kafka"));
        write("graphs/java-backend.yml", GRAPH + """
                  - name: 分布式
                    skills:
                      - { slug: kafka, tier: COMMON%s }
                """.formatted(fields));
    }

    @Test
    void 上级不在图谱里时报错() throws IOException {
        writeKafka(", column: 2, parent: zookeeper");

        assertThatThrownBy(this::load).hasMessageContaining("kafka 的上级 zookeeper 不在图谱里");
    }

    @Test
    void 上级绕成一圈时报错() throws IOException {
        write("graphs/java-backend.yml", GRAPH
                .replace("tier: REQUIRED, column: 0", "tier: REQUIRED, parent: mysql")
                .replace("tier: BONUS, column: 1", "tier: BONUS, parent: redis"));

        assertThatThrownBy(this::load).hasMessageContaining("redis 往上找上级时绕成了一圈");
    }

    @Test
    void 没有下级的要写列号_有下级的不能写() throws IOException {
        writeKafka("");
        assertThatThrownBy(this::load).hasMessageContaining("kafka 没有下级，要写 column");

        writeKafka(", column: 2, parent: mysql");
        assertThatThrownBy(this::load).hasMessageContaining("mysql 有下级，自动放在下级的正中，不要写 column");
    }

    @Test
    void 画在同一个位置时报错() throws IOException {
        writeKafka(", column: 1");

        assertThatThrownBy(this::load).hasMessageContaining("mysql 和 kafka 画在了同一个位置");
    }

    private void writeLinks(String... links) throws IOException {
        write("graphs/java-backend.yml", GRAPH + "links:\n  - " + String.join("\n  - ", links) + "\n");
    }

    @Test
    void 读出相通的地方() throws IOException {
        writeLinks("{ between: [redis.a, mysql.b], why: 一个道理 }");

        assertThat(load().links()).containsExactly(new TopicLink("redis.a", "mysql.b", "一个道理"));
    }

    @Test
    void 没写相通的地方时是空的() {
        assertThat(load().links()).isEmpty();
    }

    @Test
    void 相通的地方写错时报错() throws IOException {
        writeLinks(
                "{ between: [redis.a, mysql.zzz], why: 主题写错了 }",
                "{ between: [redis.a, redis.b], why: 同一个技能 }",
                "{ between: [redis.a, mysql.a], why: 写了两次 }",
                "{ between: [mysql.a, redis.a], why: 反过来也算重复 }",
                "{ between: [redis.a], why: 只有一头 }",
                "{ between: [redis.b, mysql.b] }");

        assertThatThrownBy(this::load)
                .hasMessageContaining("没有主题 mysql.zzz")
                .hasMessageContaining("redis.a 和 redis.b 在同一个技能下")
                .hasMessageContaining("mysql.a 和 redis.a 写了不止一次")
                .hasMessageContaining("要写两个主题，现在是 [redis.a]")
                .hasMessageContaining("redis.b 和 mysql.b 缺少 why");
    }

    // ---- 官方题（#144，决策 061） ----

    @Test
    void 官方题按文件里的顺序读出来_带上所属的技能() throws IOException {
        writeRedisTemplates(TEMPLATE + """
                - slug: redis.second
                  version: 2
                  status: DRAFT
                  depth: DEEP
                  topic: redis.b
                  type: CONCEPT
                  title: 第二道题？
                  summary: 要点二
                  sources:
                    - { name: 《Redis 设计与实现》 }
                  changes:
                    - 改正了默认值
                """);

        List<Template> templates = loadCatalog().templates();

        assertThat(templates).containsExactly(
                new Template("redis", "redis.first", 1, TemplateStatus.REVIEWED, Depth.MAIN, "redis.a", "MECHANISM",
                        "第一道题？", "要点", List.of(new TemplateSource("官方文档", "https://redis.io/docs/")), List.of()),
                new Template("redis", "redis.second", 2, TemplateStatus.DRAFT, Depth.DEEP, "redis.b", "CONCEPT",
                        "第二道题？", "要点二", List.of(new TemplateSource("《Redis 设计与实现》", null)),
                        List.of("改正了默认值")));
    }

    @Test
    void 改了版本没写改了什么_写多了_写了空的都报错() throws IOException {
        writeRedisTemplates(TEMPLATE.replace("version: 1", "version: 3\n  changes: [第 2 版改了什么]")
                + TEMPLATE.replace("redis.first", "redis.extra").replace("version: 1", "version: 1\n  changes: [第 1 版不用写]")
                + TEMPLATE.replace("redis.first", "redis.blank").replace("version: 1", "version: 2\n  changes: [' ']"));

        assertThatThrownBy(this::load).hasMessageContainingAll(
                "redis.first 从第 2 版起，每版要在 changes 里写一句改了什么：version 是 3，应该有 2 句",
                "redis.extra 从第 2 版起，每版要在 changes 里写一句改了什么：version 是 1，应该有 0 句",
                "redis.blank 从第 2 版起，每版要在 changes 里写一句改了什么：version 是 2，应该有 1 句");
    }

    @Test
    void 没写官方题的技能_官方题为空() {
        assertThat(loadCatalog().templates()).isEmpty();
    }

    @Test
    void 官方题的格式不对时一次列出全部问题() throws IOException {
        writeRedisTemplates("""
                - slug: mysql.wrong-skill
                  version: 0
                  topic: mysql.a
                  type: EXPERIENCE
                  title: " "
                  summary: 要点
                  sources:
                    - { name: 某篇文章, url: ftp://example.com }
                - slug: redis.no-source
                  version: 1
                  status: REVIEWED
                  depth: FOLLOW_UP
                  topic: redis.a
                  type: CONCEPT
                  title: 没写出处？
                  summary: 要点
                """);

        assertThatThrownBy(this::load).hasMessageContainingAll(
                "官方题 slug 要写成 redis.xxx，现在是 mysql.wrong-skill",
                "mysql.wrong-skill 的 version 要从 1 开始",
                "mysql.wrong-skill 缺少 status",
                "mysql.wrong-skill 缺少 depth",
                "mysql.wrong-skill 的 topic 要是这个技能的主题，现在是 mysql.a",
                "mysql.wrong-skill 的 type 要是",
                "mysql.wrong-skill 缺少 title 或 summary",
                "mysql.wrong-skill 的出处网址要以 http:// 或 https:// 开头",
                "redis.no-source 至少要写一个出处");
    }

    @Test
    void 官方题的slug重复或和主题重名时报错() throws IOException {
        writeRedisTemplates(TEMPLATE + TEMPLATE + TEMPLATE.replace("slug: redis.first", "slug: redis.a"));

        assertThatThrownBy(this::load).hasMessageContainingAll("官方题 redis.first 重复了", "官方题 redis.a 和主题重名了");
    }

    @Test
    void 深度写错时报错() throws IOException {
        writeRedisTemplates(TEMPLATE.replace("depth: MAIN", "depth: CORE"));

        assertThatThrownBy(this::load).hasMessageContaining("redis.yml 的格式不对");
    }
}
