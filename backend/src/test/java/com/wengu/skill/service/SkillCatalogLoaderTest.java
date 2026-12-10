package com.wengu.skill.service;

import com.wengu.skill.dto.Skill;
import com.wengu.skill.dto.SkillGraph;
import com.wengu.skill.dto.Tier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
                  - { slug: redis, tier: REQUIRED }
                  - { slug: mysql, tier: BONUS }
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
        return SkillCatalogLoader.load(dir.toUri().toString());
    }

    @Test
    void 仓库里的内容能读出来且格式正确() {
        SkillGraph graph = SkillCatalogLoader.load(SkillService.CONTENT_LOCATION);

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
                      - { slug: redis, tier: COMMON }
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
}
