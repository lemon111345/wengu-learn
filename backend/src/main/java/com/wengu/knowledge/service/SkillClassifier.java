package com.wengu.knowledge.service;

import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.SkillAssignment;
import com.wengu.knowledge.dto.SkillClassificationResult;
import com.wengu.llm.dto.LlmResult;
import com.wengu.llm.service.LlmOutputParseException;
import com.wengu.llm.service.LlmService;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.dto.Topic;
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
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 调用模型给一组知识点选主技能（#140，决策 049 第 5 节、决策 057）。只管一次请求，不读写数据库；
 * 取哪些知识点、结果怎么写回，在 {@link SkillClassificationService}。
 * <p>
 * system prompt 是 resources/prompts 下的说明，加上按官方技能生成的技能列表，启动时拼好。
 */
@Service
public class SkillClassifier {

    private static final Logger log = LoggerFactory.getLogger(SkillClassifier.class);

    public static final String PROMPT_VERSION = "v1";

    /** 分类要的是稳定：同一个知识点每次分到同一个技能 */
    static final double TEMPERATURE = 0.0;

    /** 要点只给前面这么多字：判断技能看标题和开头就够了，源码题的要点很长 */
    static final int SUMMARY_LIMIT = 300;

    /** 输出解析不了或者不完整时，再试一次 */
    private static final int MAX_ATTEMPTS = 2;

    private static final String PROMPT_PATH = "prompts/skill-classification-" + PROMPT_VERSION + ".md";

    /** 一个要分类的知识点 */
    public record Candidate(long id, KnowledgePointType type, String title, String summary) {
    }

    private final LlmService llmService;
    private final SkillService skillService;
    private final String systemPrompt;

    public SkillClassifier(LlmService llmService, SkillService skillService) {
        this.llmService = llmService;
        this.skillService = skillService;
        this.systemPrompt = loadPrompt() + "\n" + formatSkills(skillService.graph().skills());
    }

    /**
     * 给这些知识点选技能。
     * <p>
     * 结果按知识点 id，值是官方技能的 slug 或 {@link SkillValue#OTHER}；模型写了不在列表里的 slug，按“其他”处理。
     * 第一次的输出解析不了、或者漏了知识点，再试一次；还不完整时返回已经分好的那部分，漏掉的不在结果里，
     * 调用方让它们留在“还没分”，下次再分。
     *
     * @throws com.wengu.llm.service.LlmException 模型调用本身出错（Key 不对、超时等），重试也没用，直接抛出
     */
    public Map<Long, String> classify(List<Candidate> candidates) {
        String user = formatCandidates(candidates);
        Map<Long, String> best = Map.of();
        for (int attempt = 1; attempt <= MAX_ATTEMPTS && best.size() < candidates.size(); attempt++) {
            Map<Long, String> result;
            try {
                LlmResult<SkillClassificationResult> llm = llmService.call(systemPrompt, user,
                        SkillClassificationResult.class, TEMPERATURE);
                result = toAssignments(llm.content(), candidates);
            } catch (LlmOutputParseException e) {
                log.warn("技能分类的输出解析不了（第 {} 次）：{}", attempt, e.getMessage());
                continue;
            }
            if (result.size() < candidates.size()) {
                log.warn("技能分类漏了知识点（第 {} 次）：{} 个只分了 {} 个", attempt, candidates.size(), result.size());
            }
            if (result.size() > best.size()) {
                best = result;
            }
        }
        return best;
    }

    /**
     * 把模型的输出对回知识点 id。编号超出范围的忽略；同一个编号出现多次时取第一次，后面的忽略。
     */
    Map<Long, String> toAssignments(SkillClassificationResult result, List<Candidate> candidates) {
        Map<Long, String> assigned = new LinkedHashMap<>();
        if (result == null || result.assignments() == null) {
            return assigned;
        }
        for (SkillAssignment a : result.assignments()) {
            if (a == null || a.id() < 1 || a.id() > candidates.size()) {
                continue;
            }
            long kpId = candidates.get(a.id() - 1).id();
            String skill = a.skill() == null ? null : a.skill().strip();
            if (!skillService.exists(skill) && !SkillValue.OTHER.equals(skill)) {
                log.info("技能分类给了不在列表里的 slug，按“其他”处理：{}", skill);
                skill = SkillValue.OTHER;
            }
            assigned.putIfAbsent(kpId, skill);
        }
        return assigned;
    }

    /**
     * 用户消息：每个知识点一段，“[编号] （类型）标题”，下一行是要点的开头。编号从 1 开始。
     */
    static String formatCandidates(List<Candidate> candidates) {
        String body = IntStream.range(0, candidates.size())
                .mapToObj(i -> {
                    Candidate c = candidates.get(i);
                    return "[" + (i + 1) + "] （" + c.type().label() + "）" + c.title().strip()
                            + "\n要点：" + truncate(c.summary());
                })
                .collect(Collectors.joining("\n\n"));
        return "以下是 " + candidates.size() + " 个知识点，方括号内是编号：\n\n" + body;
    }

    /** 技能列表：每行“slug：名字。范围。主题：……”，“总览”不列，它对判断范围没有帮助 */
    static String formatSkills(List<Skill> skills) {
        return skills.stream()
                .map(s -> "- " + s.slug() + "：" + s.name() + "。" + s.description() + "。主题："
                        + s.topics().stream().skip(1).map(Topic::name).collect(Collectors.joining("、")))
                .collect(Collectors.joining("\n"));
    }

    private static String truncate(String summary) {
        String s = summary == null ? "" : summary.strip().replaceAll("\\s+", " ");
        return s.length() <= SUMMARY_LIMIT ? s : s.substring(0, SUMMARY_LIMIT) + "……";
    }

    private static String loadPrompt() {
        try {
            return new ClassPathResource(PROMPT_PATH).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("读取 prompt 失败: " + PROMPT_PATH, e);
        }
    }
}
