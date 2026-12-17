package com.wengu.skill.service;

import com.wengu.skill.dto.Depth;
import com.wengu.skill.dto.SkillGraph;
import com.wengu.skill.dto.Template;
import com.wengu.skill.dto.TemplateSource;
import com.wengu.skill.dto.TemplateStatus;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 官方题的查询和草稿开关（#144，决策 061） */
class SkillServiceTest {

    private static final SkillGraph GRAPH = new SkillGraph("g", "图谱", List.of(), List.of());

    private static Template template(String skill, String slug, TemplateStatus status) {
        return new Template(skill, slug, 1, status, Depth.MAIN, skill + ".overview", "CONCEPT", slug + "？", "要点",
                List.of(new TemplateSource("官方文档", null)), List.of());
    }

    private static final List<Template> TEMPLATES = List.of(
            template("redis", "redis.one", TemplateStatus.REVIEWED),
            template("mysql", "mysql.one", TemplateStatus.EXPERT_REVIEWED),
            template("redis", "redis.draft", TemplateStatus.DRAFT),
            template("redis", "redis.two", TemplateStatus.REVIEWED));

    private static SkillService service(boolean showDrafts) {
        return new SkillService(new SkillCatalogLoader.Catalog(GRAPH, TEMPLATES), showDrafts);
    }

    @Test
    void 关掉开关后看不到草稿() {
        SkillService skills = service(false);

        assertThat(skills.templates("redis")).extracting(Template::slug).containsExactly("redis.one", "redis.two");
        assertThat(skills.findTemplate("redis.draft")).isEmpty();
        assertThat(skills.findTemplate("mysql.one")).isPresent();
    }

    @Test
    void 打开时草稿也看得到_顺序不变() {
        SkillService skills = service(true);

        assertThat(skills.templates("redis")).extracting(Template::slug)
                .containsExactly("redis.one", "redis.draft", "redis.two");
        assertThat(skills.findTemplate("redis.draft")).isPresent();
    }

    @Test
    void 没有官方题的技能和不存在的slug() {
        SkillService skills = service(false);

        assertThat(skills.templates("jvm")).isEmpty();
        assertThat(skills.findTemplate(null)).isEmpty();
        assertThat(skills.findTemplate("jvm.nothing")).isEmpty();
    }
}
