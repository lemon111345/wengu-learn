package com.wengu.knowledge.service;

import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.SkillAssignment;
import com.wengu.knowledge.dto.SkillClassificationResult;
import com.wengu.llm.dto.LlmResult;
import com.wengu.llm.service.LlmException;
import com.wengu.llm.service.LlmOutputParseException;
import com.wengu.llm.service.LlmService;
import com.wengu.skill.service.SkillService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 给知识点选技能的一次请求（#140，决策 057）：提示词的内容、结果对回 id、重试。用仓库里真实的技能列表。 */
class SkillClassifierTest {

    private LlmService llm;
    private SkillClassifier classifier;

    private static final List<SkillClassifier.Candidate> CANDIDATES = List.of(
            new SkillClassifier.Candidate(101, KnowledgePointType.MECHANISM, "Spring 的三级缓存", "解决循环依赖"),
            new SkillClassifier.Candidate(205, KnowledgePointType.CONCEPT, "什么是 Vue 的响应式", "数据劫持"),
            new SkillClassifier.Candidate(309, KnowledgePointType.COMPARISON, "RDB 和 AOF", "持久化"));

    @BeforeEach
    void setUp() {
        llm = mock(LlmService.class);
        classifier = new SkillClassifier(llm, new SkillService());
    }

    private void reply(SkillAssignment... assignments) {
        when(llm.call(anyString(), anyString(), eq(SkillClassificationResult.class), anyDouble()))
                .thenReturn(result(assignments));
    }

    private static LlmResult<SkillClassificationResult> result(SkillAssignment... assignments) {
        return new LlmResult<>(new SkillClassificationResult(List.of(assignments)), "raw", "test-model", "stop", 100, 50);
    }

    @Test
    void 按编号对回知识点id() {
        reply(new SkillAssignment(1, "spring"), new SkillAssignment(2, "other"), new SkillAssignment(3, "redis"));

        assertThat(classifier.classify(CANDIDATES)).containsExactlyInAnyOrderEntriesOf(
                Map.of(101L, "spring", 205L, "other", 309L, "redis"));
    }

    @Test
    void 不在列表里的slug按其他处理() {
        reply(new SkillAssignment(1, "spring-boot"), new SkillAssignment(2, "frontend"), new SkillAssignment(3, " redis "));

        assertThat(classifier.classify(CANDIDATES)).containsExactlyInAnyOrderEntriesOf(
                Map.of(101L, "other", 205L, "other", 309L, "redis"));
    }

    @Test
    void 编号超出范围的忽略_重复的取第一次() {
        reply(new SkillAssignment(1, "spring"), new SkillAssignment(1, "jvm"), new SkillAssignment(9, "redis"),
                new SkillAssignment(2, "other"), new SkillAssignment(3, "redis"));

        assertThat(classifier.classify(CANDIDATES)).containsEntry(101L, "spring").hasSize(3);
    }

    @Test
    void 漏了知识点时再试一次() {
        when(llm.call(anyString(), anyString(), eq(SkillClassificationResult.class), anyDouble()))
                .thenReturn(result(new SkillAssignment(1, "spring")))
                .thenReturn(result(new SkillAssignment(1, "spring"), new SkillAssignment(2, "other"),
                        new SkillAssignment(3, "redis")));

        assertThat(classifier.classify(CANDIDATES)).hasSize(3);
        verify(llm, times(2)).call(anyString(), anyString(), eq(SkillClassificationResult.class), anyDouble());
    }

    @Test
    void 两次都不完整时返回分得多的那次() {
        when(llm.call(anyString(), anyString(), eq(SkillClassificationResult.class), anyDouble()))
                .thenReturn(result(new SkillAssignment(1, "spring"), new SkillAssignment(3, "redis")))
                .thenReturn(result(new SkillAssignment(2, "other")));

        assertThat(classifier.classify(CANDIDATES)).containsOnlyKeys(101L, 309L);
    }

    @Test
    void 解析不了时再试一次() {
        when(llm.call(anyString(), anyString(), eq(SkillClassificationResult.class), anyDouble()))
                .thenThrow(new LlmOutputParseException("返回内容不符合要求的 JSON 结构", null, null))
                .thenReturn(result(new SkillAssignment(1, "spring"), new SkillAssignment(2, "other"),
                        new SkillAssignment(3, "redis")));

        assertThat(classifier.classify(CANDIDATES)).hasSize(3);
    }

    @Test
    void 模型调用出错时直接抛出_不重试() {
        when(llm.call(anyString(), anyString(), eq(SkillClassificationResult.class), anyDouble()))
                .thenThrow(new LlmException(ErrorCode.LLM_AUTH_FAILED));

        assertThatThrownBy(() -> classifier.classify(CANDIDATES)).isInstanceOf(LlmException.class);
        verify(llm, times(1)).call(anyString(), anyString(), any(), anyDouble());
    }

    @Test
    void 提示词带技能列表_用户消息带编号类型和截断的要点() {
        reply(new SkillAssignment(1, "spring"), new SkillAssignment(2, "other"), new SkillAssignment(3, "redis"));
        String longSummary = "很长的要点。".repeat(100);

        classifier.classify(List.of(CANDIDATES.get(0), CANDIDATES.get(1),
                new SkillClassifier.Candidate(309, KnowledgePointType.COMPARISON, "RDB 和 AOF", longSummary)));

        ArgumentCaptor<String> system = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
        verify(llm).call(system.capture(), user.capture(), eq(SkillClassificationResult.class), eq(0.0));
        assertThat(system.getValue())
                .contains("- spring：Spring。")
                .contains("主题：IoC 与 Bean 生命周期、")
                .doesNotContain("主题：总览");
        assertThat(user.getValue())
                .startsWith("以下是 3 个知识点")
                .contains("[1] （原理机制）Spring 的三级缓存\n要点：解决循环依赖")
                .contains("[3] （对比）RDB 和 AOF")
                .contains("……")
                .doesNotContain("101");
        String third = user.getValue().substring(user.getValue().indexOf("[3]"));
        assertThat(third.length()).isLessThan(SkillClassifier.SUMMARY_LIMIT + 50);
    }
}
