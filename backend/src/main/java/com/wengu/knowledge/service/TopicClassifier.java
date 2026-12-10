package com.wengu.knowledge.service;

import com.wengu.knowledge.dto.TopicAssignment;
import com.wengu.knowledge.dto.TopicClassificationResult;
import com.wengu.llm.dto.LlmResult;
import com.wengu.llm.service.LlmOutputParseException;
import com.wengu.llm.service.LlmService;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.service.SkillService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 调用模型给同一个技能下的一组知识点选主题（#157，决策 056 第 2 节、决策 058）。只管一次请求，不读写数据库；
 * 取哪些知识点、结果怎么写回，在 {@link SkillClassificationService}。
 * <p>
 * 每次只在一个技能的 3～8 个主题里选，比一次在一百多个主题里选准得多（决策 056）。
 * system prompt 是 resources/prompts 下的说明，加上这个技能和它的主题列表，启动时给每个技能拼好。
 * 知识点的写法和技能分类相同（{@link SkillClassifier#formatCandidates}）。
 */
@Service
public class TopicClassifier {

    private static final Logger log = LoggerFactory.getLogger(TopicClassifier.class);

    public static final String PROMPT_VERSION = "v1";

    /** 输出解析不了或者不完整时，再试一次（同技能分类） */
    private static final int MAX_ATTEMPTS = 2;

    private static final String PROMPT_PATH = "prompts/topic-classification-" + PROMPT_VERSION + ".md";

    private final LlmService llmService;
    /** 技能 slug → 这个技能的 system prompt */
    private final Map<String, String> systemPrompts;

    public TopicClassifier(LlmService llmService, SkillService skillService) {
        this.llmService = llmService;
        String prompt = loadPrompt();
        this.systemPrompts = skillService.graph().skills().stream()
                .collect(Collectors.toMap(Skill::slug, skill -> prompt + "\n" + formatSkill(skill)));
    }

    /**
     * 给这个技能下的知识点选主题。
     * <p>
     * 结果按知识点 id，值是这个技能下的主题 slug 或 {@link TopicValue#NONE}；模型写了不在列表里的 slug，按“没分主题”处理。
     * 重试规则同 {@link SkillClassifier#classify}：漏掉的不在结果里，调用方让它们留在“还没分”。
     *
     * @throws com.wengu.llm.service.LlmException 模型调用本身出错（Key 不对、超时等），直接抛出
     */
    public Map<Long, String> classify(Skill skill, List<SkillClassifier.Candidate> candidates) {
        String system = systemPrompts.get(skill.slug());
        String user = SkillClassifier.formatCandidates(candidates);
        Map<Long, String> best = Map.of();
        for (int attempt = 1; attempt <= MAX_ATTEMPTS && best.size() < candidates.size(); attempt++) {
            Map<Long, String> result;
            try {
                LlmResult<TopicClassificationResult> llm = llmService.call(system, user,
                        TopicClassificationResult.class, SkillClassifier.TEMPERATURE);
                result = toAssignments(llm.content(), skill, candidates);
            } catch (LlmOutputParseException e) {
                log.warn("主题分类的输出解析不了（{}，第 {} 次）：{}", skill.slug(), attempt, e.getMessage());
                continue;
            }
            if (result.size() < candidates.size()) {
                log.warn("主题分类漏了知识点（{}，第 {} 次）：{} 个只分了 {} 个",
                        skill.slug(), attempt, candidates.size(), result.size());
            }
            if (result.size() > best.size()) {
                best = result;
            }
        }
        return best;
    }

    /** 把模型的输出对回知识点 id。编号超出范围的忽略；同一个编号出现多次时取第一次 */
    Map<Long, String> toAssignments(TopicClassificationResult result, Skill skill,
                                    List<SkillClassifier.Candidate> candidates) {
        Map<Long, String> assigned = new LinkedHashMap<>();
        if (result == null || result.assignments() == null) {
            return assigned;
        }
        for (TopicAssignment a : result.assignments()) {
            if (a == null || a.id() < 1 || a.id() > candidates.size()) {
                continue;
            }
            long kpId = candidates.get(a.id() - 1).id();
            String topic = a.topic() == null ? null : a.topic().strip();
            if (!TopicValue.belongsTo(topic, skill) && !TopicValue.NONE.equals(topic)) {
                log.info("主题分类给了不在 {} 里的 slug，按“没分主题”处理：{}", skill.slug(), topic);
                topic = TopicValue.NONE;
            }
            assigned.putIfAbsent(kpId, topic);
        }
        return assigned;
    }

    /** 技能和它的主题：主题每行“slug：名字。范围”，按技能文件的顺序，第一个是“总览” */
    static String formatSkill(Skill skill) {
        Function<String, String> period = s -> s.endsWith("。") ? s : s + "。";
        String topics = skill.topics().stream()
                .map(t -> "- " + t.slug() + "：" + t.name() + "。" + period.apply(t.description()))
                .collect(Collectors.joining("\n"));
        return "## 技能\n\n" + skill.name() + "：" + period.apply(skill.description())
                + "\n\n## 主题列表\n\n每行是“slug：名字。范围”。\n\n" + topics;
    }

    private static String loadPrompt() {
        try {
            return new ClassPathResource(PROMPT_PATH).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("读取 prompt 失败: " + PROMPT_PATH, e);
        }
    }
}
