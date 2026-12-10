package com.wengu.knowledge.service;

import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.TopicAssignment;
import com.wengu.knowledge.dto.TopicClassificationResult;
import com.wengu.llm.dto.LlmResult;
import com.wengu.llm.service.LlmException;
import com.wengu.llm.service.LlmOutputParseException;
import com.wengu.llm.service.LlmService;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.service.SkillService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 给同一个技能下的知识点选主题的一次请求（#157，决策 058）：提示词的内容、结果对回 id、重试。用仓库里真实的技能文件。 */
class TopicClassifierTest {

    private static final SkillService SKILLS = new SkillService();
    private static final Skill SPRING = SKILLS.find("spring").orElseThrow();

    private static final List<SkillClassifier.Candidate> CANDIDATES = List.of(
            new SkillClassifier.Candidate(101, KnowledgePointType.MECHANISM, "Spring 的三级缓存", "解决循环依赖"),
            new SkillClassifier.Candidate(205, KnowledgePointType.TROUBLESHOOTING, "@Transactional 失效", "同类调用"),
            new SkillClassifier.Candidate(309, KnowledgePointType.ENUMERATION, "Spring 用到了哪些设计模式", "工厂、代理"));

    private LlmService llm;
    private TopicClassifier classifier;

    @BeforeEach
    void setUp() {
        llm = mock(LlmService.class);
        classifier = new TopicClassifier(llm, SKILLS);
    }

    private void reply(TopicAssignment... assignments) {
        when(llm.call(anyString(), anyString(), eq(TopicClassificationResult.class), anyDouble()))
                .thenReturn(result(assignments));
    }

    private static LlmResult<TopicClassificationResult> result(TopicAssignment... assignments) {
        return new LlmResult<>(new TopicClassificationResult(List.of(assignments)), "raw", "test-model", "stop", 100, 50);
    }

    @Test
    void 按编号对回知识点id() {
        reply(new TopicAssignment(1, "spring.ioc"), new TopicAssignment(2, "spring.transaction"),
                new TopicAssignment(3, "spring.overview"));

        assertThat(classifier.classify(SPRING, CANDIDATES)).containsExactlyInAnyOrderEntriesOf(
                Map.of(101L, "spring.ioc", 205L, "spring.transaction", 309L, "spring.overview"));
    }

    @Test
    void 别的技能的主题和不存在的slug按没分主题处理() {
        reply(new TopicAssignment(1, "mysql.index"), new TopicAssignment(2, "spring.cloud"),
                new TopicAssignment(3, " none "));

        assertThat(classifier.classify(SPRING, CANDIDATES)).containsExactlyInAnyOrderEntriesOf(
                Map.of(101L, "none", 205L, "none", 309L, "none"));
    }

    @Test
    void 编号超出范围的忽略_重复的取第一次() {
        reply(new TopicAssignment(1, "spring.ioc"), new TopicAssignment(1, "spring.aop"), new TopicAssignment(7, "spring.mvc"),
                new TopicAssignment(2, "spring.transaction"), new TopicAssignment(3, "spring.overview"));

        assertThat(classifier.classify(SPRING, CANDIDATES)).containsEntry(101L, "spring.ioc").hasSize(3);
    }

    @Test
    void 漏了时再试一次_两次都不完整时取多的那次() {
        when(llm.call(anyString(), anyString(), eq(TopicClassificationResult.class), anyDouble()))
                .thenReturn(result(new TopicAssignment(1, "spring.ioc"), new TopicAssignment(2, "spring.transaction")))
                .thenReturn(result(new TopicAssignment(3, "spring.overview")));

        assertThat(classifier.classify(SPRING, CANDIDATES)).containsOnlyKeys(101L, 205L);
        verify(llm, times(2)).call(anyString(), anyString(), eq(TopicClassificationResult.class), anyDouble());
    }

    @Test
    void 输出解析不了时再试一次() {
        when(llm.call(anyString(), anyString(), eq(TopicClassificationResult.class), anyDouble()))
                .thenThrow(new LlmOutputParseException("返回内容不符合要求的 JSON 结构", null, null))
                .thenReturn(result(new TopicAssignment(1, "spring.ioc"), new TopicAssignment(2, "spring.transaction"),
                        new TopicAssignment(3, "spring.overview")));

        assertThat(classifier.classify(SPRING, CANDIDATES)).hasSize(3);
    }

    @Test
    void 模型调用出错时不重试直接抛出() {
        when(llm.call(anyString(), anyString(), eq(TopicClassificationResult.class), anyDouble()))
                .thenThrow(new LlmException(ErrorCode.LLM_AUTH_FAILED));

        assertThatThrownBy(() -> classifier.classify(SPRING, CANDIDATES)).isInstanceOf(LlmException.class);
        verify(llm, times(1)).call(anyString(), anyString(), eq(TopicClassificationResult.class), anyDouble());
    }

    @Test
    void 提示词只有这一个技能和它的主题_温度为0() {
        reply(new TopicAssignment(1, "spring.ioc"), new TopicAssignment(2, "spring.transaction"),
                new TopicAssignment(3, "spring.overview"));
        ArgumentCaptor<String> system = ArgumentCaptor.captor();
        ArgumentCaptor<String> user = ArgumentCaptor.captor();

        classifier.classify(SPRING, CANDIDATES);

        verify(llm).call(system.capture(), user.capture(), eq(TopicClassificationResult.class), eq(0.0));
        assertThat(system.getValue())
                .contains("## 技能\n\nSpring：")
                .contains("- spring.overview：总览。")
                .contains("- spring.ioc：IoC 与 Bean 生命周期。依赖注入")
                .doesNotContain("mysql.");
        assertThat(user.getValue()).contains("[2] （排查实战）@Transactional 失效\n要点：同类调用");
    }
}
