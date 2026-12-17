package com.wengu.knowledge.service;

import com.wengu.common.exception.BusinessException;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.TemplateMatch;
import com.wengu.knowledge.dto.TemplateMatchResult;
import com.wengu.llm.dto.LlmResult;
import com.wengu.llm.service.LlmException;
import com.wengu.llm.service.LlmOutputParseException;
import com.wengu.llm.service.LlmService;
import com.wengu.skill.dto.Depth;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.dto.Template;
import com.wengu.skill.dto.TemplateSource;
import com.wengu.skill.dto.TemplateStatus;
import com.wengu.skill.service.SkillService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 把官方题和已有的题对照的一次请求（#144，决策 061）：提示词的内容、按点到的比例判断、冲突和编号不对时从严、重试。 */
class TemplateMatcherTest {

    private static final Skill MYSQL = new SkillService().find("mysql").orElseThrow();

    private static final List<Template> TEMPLATES = List.of(template("mysql.one", "索引有哪些类型？"),
            template("mysql.two", "事务有哪四个特性？"), template("mysql.three", "MVCC 是怎么实现的？"));

    private static final List<TemplateMatcher.Existing> EXISTING = List.of(
            new TemplateMatcher.Existing(101, "说说索引的类型", "B+ 树、哈希"),
            new TemplateMatcher.Existing(205, "ACID 是什么", "原子性、一致性"));

    private LlmService llm;
    private TemplateMatcher matcher;

    private static Template template(String slug, String title) {
        return new Template("mysql", slug, 1, TemplateStatus.REVIEWED, Depth.MAIN, "mysql.index", "CONCEPT", title,
                "- " + title + " 一\n- " + title + " 二\n- " + title + " 三", List.of(new TemplateSource("MySQL 官方文档", null)), List.of());
    }

    private static TemplateMatch match(int template, Integer existing, Integer... covered) {
        return new TemplateMatch(template, existing, List.of(covered));
    }

    @BeforeEach
    void setUp() {
        llm = mock(LlmService.class);
        matcher = new TemplateMatcher(llm);
    }

    private void reply(TemplateMatch... matches) {
        when(llm.call(anyString(), anyString(), eq(TemplateMatchResult.class), anyDouble())).thenReturn(result(matches));
    }

    private static LlmResult<TemplateMatchResult> result(TemplateMatch... matches) {
        return new LlmResult<>(new TemplateMatchResult(List.of(matches)), "raw", "test-model", "stop", 100, 50);
    }

    private static LlmOutputParseException unparsable() {
        return new LlmOutputParseException("不是 JSON", new LlmResult<>(null, "哦", "test-model", "stop", 100, 5), null);
    }

    private void verifyCalls(int count) {
        verify(llm, times(count)).call(anyString(), anyString(), eq(TemplateMatchResult.class), anyDouble());
    }

    @Test
    void 点到五分之三以上才默认算同一道_没点到的列出原文() {
        reply(match(1, 1, 1, 3), match(2, 2, 2), match(3, null));

        TemplateMatcher.Result result = matcher.match(MYSQL, TEMPLATES, EXISTING);

        assertThat(result.closest()).containsOnlyKeys("mysql.one", "mysql.two")
                .containsEntry("mysql.one", new TemplateMatcher.Closest(101, List.of("索引有哪些类型？ 二"), true))
                .containsEntry("mysql.two", new TemplateMatcher.Closest(205,
                        List.of("事务有哪四个特性？ 一", "事务有哪四个特性？ 三"), false));
        assertThat(result.model()).isEqualTo("test-model");
        assertThat(result.promptTokens()).isEqualTo(100);
        assertThat(result.completionTokens()).isEqualTo(50);
        verifyCalls(1);
    }

    @ParameterizedTest(name = "{0} 条点到 {1} 条：{2}")
    @CsvSource({"4,3,true", "4,2,false", "5,3,true", "5,2,false", "6,4,true", "6,3,false", "7,5,true", "7,4,false"})
    void 要点条数不同时的分界(int total, int covered, boolean same) {
        String summary = IntStream.rangeClosed(1, total).mapToObj(i -> "- 要点 " + i).collect(Collectors.joining("\n"));
        Template template = new Template("mysql", "mysql.one", 1, TemplateStatus.REVIEWED, Depth.MAIN, "mysql.index",
                "CONCEPT", "索引有哪些类型？", summary, List.of(new TemplateSource("MySQL 官方文档", null)), List.of());
        reply(match(1, 1, IntStream.rangeClosed(1, covered).boxed().toArray(Integer[]::new)));

        TemplateMatcher.Closest closest = matcher.match(MYSQL, List.of(template), EXISTING).closest().get("mysql.one");

        assertThat(closest.missing()).hasSize(total - covered);
        assertThat(closest.same()).isEqualTo(same);
    }

    @Test
    void 两道官方题都够得上同一个知识点时默认都不算() {
        reply(match(1, 1, 1, 2, 3), match(2, 1, 1, 2), match(3, 2, 1, 2, 3));

        Map<String, TemplateMatcher.Closest> closest = matcher.match(MYSQL, TEMPLATES, EXISTING).closest();

        assertThat(closest.get("mysql.one")).isEqualTo(new TemplateMatcher.Closest(101, List.of(), false));
        assertThat(closest.get("mysql.two").same()).isFalse();
        assertThat(closest.get("mysql.three").same()).isTrue();
    }

    @Test
    void 没够上的不算占用_另一道照样算同一道() {
        reply(match(1, 1, 1), match(2, 1, 1, 2, 3), match(3, null));

        Map<String, TemplateMatcher.Closest> closest = matcher.match(MYSQL, TEMPLATES, EXISTING).closest();

        assertThat(closest.get("mysql.one").same()).isFalse();
        assertThat(closest.get("mysql.two").same()).isTrue();
    }

    @Test
    void 编号不存在的不算_同一道官方题重复时取第一次() {
        // 要点编号 9 不存在，T2 只点到一条；E9、E0、T7 都不存在
        reply(match(1, 9, 1, 2, 3), match(2, 2, 1, 9), match(2, 1, 1, 2, 3), match(3, 0, 1, 2, 3), match(7, 1, 1));

        assertThat(matcher.match(MYSQL, TEMPLATES, EXISTING).closest()).containsOnlyKeys("mysql.two")
                .containsEntry("mysql.two", new TemplateMatcher.Closest(205,
                        List.of("事务有哪四个特性？ 二", "事务有哪四个特性？ 三"), false));
        verifyCalls(1);
    }

    @Test
    void 点到的编号是空的或者带空值时不出错() {
        reply(new TemplateMatch(1, 1, null), new TemplateMatch(2, 2, Arrays.asList(1, null, 2)), match(3, null));

        Map<String, TemplateMatcher.Closest> closest = matcher.match(MYSQL, TEMPLATES, EXISTING).closest();

        assertThat(closest.get("mysql.one").missing()).hasSize(3);
        assertThat(closest.get("mysql.two").same()).isTrue();
    }

    @Test
    void 漏了时再试一次_还漏的按没有接近的_token累加() {
        when(llm.call(anyString(), anyString(), eq(TemplateMatchResult.class), anyDouble()))
                .thenReturn(result(match(1, 1, 1, 2, 3)))
                .thenReturn(result(match(1, 1, 1, 2, 3), match(2, 2, 1, 2, 3)));

        TemplateMatcher.Result result = matcher.match(MYSQL, TEMPLATES, EXISTING);

        assertThat(result.closest()).containsOnlyKeys("mysql.one", "mysql.two");
        assertThat(result.promptTokens()).isEqualTo(200);
        assertThat(result.completionTokens()).isEqualTo(100);
        verifyCalls(2);
    }

    @Test
    void 解析不了时再试一次_两次都不行就失败() {
        when(llm.call(anyString(), anyString(), eq(TemplateMatchResult.class), anyDouble())).thenThrow(unparsable());

        assertThatThrownBy(() -> matcher.match(MYSQL, TEMPLATES, EXISTING))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.LLM_INVALID_OUTPUT));
        verifyCalls(2);
    }

    @Test
    void 调用本身出错时不重试() {
        when(llm.call(anyString(), anyString(), eq(TemplateMatchResult.class), anyDouble()))
                .thenThrow(new LlmException(ErrorCode.LLM_AUTH_FAILED));

        assertThatThrownBy(() -> matcher.match(MYSQL, TEMPLATES, EXISTING)).isInstanceOf(LlmException.class);
        verifyCalls(1);
    }

    @Test
    void 提示词带标题和完整的要点_官方题逐条编号() {
        String longSummary = "很长的要点".repeat(200);
        reply(match(1, null), match(2, null), match(3, null));

        matcher.match(MYSQL, TEMPLATES, List.of(new TemplateMatcher.Existing(1, "长的题", longSummary)));

        ArgumentCaptor<String> system = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
        verify(llm).call(system.capture(), user.capture(), eq(TemplateMatchResult.class), eq(TemplateMatcher.TEMPERATURE));
        assertThat(system.getValue()).contains("提纲里没有点到的，就是没有");
        assertThat(user.getValue()).contains("技能：MySQL", "[E1] 长的题\n" + longSummary,
                "[T1] 索引有哪些类型？\n1. 索引有哪些类型？ 一\n2. 索引有哪些类型？ 二", "[T3] MVCC 是怎么实现的？");
    }
}
