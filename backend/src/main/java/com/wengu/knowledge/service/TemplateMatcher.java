package com.wengu.knowledge.service;

import com.wengu.common.exception.BusinessException;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.TemplateMatch;
import com.wengu.knowledge.dto.TemplateMatchResult;
import com.wengu.llm.dto.LlmResult;
import com.wengu.llm.service.LlmOutputParseException;
import com.wengu.llm.service.LlmService;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.dto.Template;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 调用模型，把一个技能的官方题和用户已有的题逐道对照，找出已经有了的（#144，决策 056 第 2 节、决策 061）。
 * 只管一个技能的一次判断，不读写数据库；取哪些题、结果怎么用，在 {@link TemplateAdoptionService}。
 * <p>
 * 模型只回答两件事：哪一道最接近、它点到了官方题的第几条要点。算不算同一道由代码按比例决定，没点到的几条原样列给用户看。
 * 让模型自己下结论、写理由时，它会把没写的内容说成“都讲到了”（决策 061 的小实验）。
 */
@Service
public class TemplateMatcher {

    private static final Logger log = LoggerFactory.getLogger(TemplateMatcher.class);

    public static final String PROMPT_VERSION = "v1";

    /** 要的是稳定：同样的题每次判断都一样 */
    static final double TEMPERATURE = 0.0;

    /** 点到官方题至少 3/5 的要点，才默认算同一道。用 2/3 时，5 条要点的题取整后要点到 4 条，偏严（决策 061 第 6 节） */
    private static final int MIN_COVERED_NUMERATOR = 3;
    private static final int MIN_COVERED_DENOMINATOR = 5;

    /** 输出解析不了或者漏了官方题时，再试一次（同技能分类） */
    private static final int MAX_ATTEMPTS = 2;

    private static final String PROMPT_PATH = "prompts/template-match-" + PROMPT_VERSION + ".md";

    /** 用户在这个技能下的一个知识点 */
    public record Existing(long id, String title, String summary) {
    }

    /**
     * 和一道官方题最接近的知识点。
     *
     * @param missing 官方题的要点里，它没点到的几条原文
     * @param same    默认算不算同一道：点到的要点够多，而且没有别的官方题也对上它
     */
    public record Closest(long kpId, List<String> missing, boolean same) {
    }

    /**
     * @param closest          官方题 slug → 最接近的知识点；没有接近的不在里面
     * @param promptTokens     各次调用累加
     * @param completionTokens 各次调用累加
     */
    public record Result(Map<String, Closest> closest, String model, int promptTokens, int completionTokens) {
    }

    private final LlmService llmService;
    private final String systemPrompt;

    public TemplateMatcher(LlmService llmService) {
        this.llmService = llmService;
        this.systemPrompt = loadPrompt();
    }

    /**
     * 判断这些官方题里哪些已经有了。
     * <p>
     * 第一次的输出解析不了、或者漏了官方题，再试一次。两次都漏了的按“没有接近的”处理；两次都解析不了时失败。
     *
     * @param templates 同一个技能的官方题，不能为空
     * @param existing  用户在这个技能下的知识点，不能为空：一道都没有时不用问模型
     * @throws com.wengu.llm.service.LlmException 模型调用本身出错（Key 不对、超时等），直接抛出
     * @throws BusinessException                  两次的输出都解析不了，为 LLM_INVALID_OUTPUT
     */
    public Result match(Skill skill, List<Template> templates, List<Existing> existing) {
        String user = formatUser(skill, templates, existing);
        Map<Integer, TemplateMatch> best = null;
        String model = null;
        int promptTokens = 0;
        int completionTokens = 0;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS && (best == null || best.size() < templates.size()); attempt++) {
            LlmResult<?> llm;
            Map<Integer, TemplateMatch> answers = null;
            try {
                LlmResult<TemplateMatchResult> result = llmService.call(systemPrompt, user, TemplateMatchResult.class,
                        TEMPERATURE);
                answers = answers(result.content(), templates.size());
                llm = result;
            } catch (LlmOutputParseException e) {
                log.warn("判断官方题的输出解析不了（{}，第 {} 次）：{}", skill.slug(), attempt, e.getMessage());
                llm = e.getResult();
            }
            model = llm.model();
            promptTokens += llm.promptTokens() == null ? 0 : llm.promptTokens();
            completionTokens += llm.completionTokens() == null ? 0 : llm.completionTokens();
            if (answers == null) {
                continue;
            }
            if (answers.size() < templates.size()) {
                log.warn("判断官方题时漏了（{}，第 {} 次）：{} 道只判断了 {} 道",
                        skill.slug(), attempt, templates.size(), answers.size());
            }
            if (best == null || answers.size() > best.size()) {
                best = answers;
            }
        }
        if (best == null) {
            throw new BusinessException(ErrorCode.LLM_INVALID_OUTPUT);
        }
        return new Result(resolve(best, templates, existing), model, promptTokens, completionTokens);
    }

    /** 每道官方题的判断，按编号。编号超出范围的忽略；同一道出现多次时取第一次 */
    private static Map<Integer, TemplateMatch> answers(TemplateMatchResult result, int templateCount) {
        Map<Integer, TemplateMatch> answers = new LinkedHashMap<>();
        if (result == null || result.matches() == null) {
            return answers;
        }
        for (TemplateMatch match : result.matches()) {
            if (match != null && match.template() >= 1 && match.template() <= templateCount) {
                answers.putIfAbsent(match.template(), match);
            }
        }
        return answers;
    }

    /**
     * 把编号对回官方题和知识点，按覆盖的比例决定默认算不算同一道。知识点的编号不存在的按“没有接近的”处理。
     * 几道官方题都够得上同一个知识点时，默认都不算：一个知识点只能对应一道官方题，分不清是哪道（决策 061）。
     */
    private static Map<String, Closest> resolve(Map<Integer, TemplateMatch> answers, List<Template> templates,
                                                List<Existing> existing) {
        Map<String, Closest> closest = new LinkedHashMap<>();
        answers.forEach((number, match) -> {
            Integer e = match.existing();
            if (e == null || e < 1 || e > existing.size()) {
                return;
            }
            Template template = templates.get(number - 1);
            List<String> points = points(template);
            // 用 HashSet：模型给的编号里可能有空值，Set.copyOf 会抛异常
            Set<Integer> covered = match.covered() == null ? Set.of() : new HashSet<>(match.covered());
            List<String> missing = IntStream.rangeClosed(1, points.size())
                    .filter(i -> !covered.contains(i))
                    .mapToObj(i -> points.get(i - 1))
                    .toList();
            boolean enough = (points.size() - missing.size()) * MIN_COVERED_DENOMINATOR
                    >= points.size() * MIN_COVERED_NUMERATOR;
            log.debug("{} 最接近 {}，点到 {}/{}", template.slug(), existing.get(e - 1).id(),
                    points.size() - missing.size(), points.size());
            closest.put(template.slug(), new Closest(existing.get(e - 1).id(), missing, enough));
        });
        Map<Long, Long> claims = closest.values().stream().filter(Closest::same)
                .collect(Collectors.groupingBy(Closest::kpId, Collectors.counting()));
        closest.replaceAll((slug, c) -> c.same() && claims.get(c.kpId()) > 1
                ? new Closest(c.kpId(), c.missing(), false) : c);
        return closest;
    }

    /** 官方题的要点，一行一条，去掉行首的“- ” */
    static List<String> points(Template template) {
        return template.summary().lines()
                .map(line -> line.strip().replaceFirst("^-\\s*", ""))
                .filter(line -> !line.isEmpty())
                .toList();
    }

    /**
     * 用户消息：先是学生的知识点，再是官方题，各带编号、标题和完整的要点，官方题的要点逐条编号。
     * 要点不截断（技能分类会截）：判断的就是要点有没有覆盖。
     */
    static String formatUser(Skill skill, List<Template> templates, List<Existing> existing) {
        String mine = IntStream.range(0, existing.size())
                .mapToObj(i -> "[E" + (i + 1) + "] " + existing.get(i).title().strip() + "\n" + existing.get(i).summary().strip())
                .collect(Collectors.joining("\n\n"));
        String official = IntStream.range(0, templates.size())
                .mapToObj(i -> "[T" + (i + 1) + "] " + templates.get(i).title().strip() + "\n" + numbered(points(templates.get(i))))
                .collect(Collectors.joining("\n\n"));
        return "技能：" + skill.name()
                + "\n\n## 学生已有的知识点（" + existing.size() + " 个）\n\n" + mine
                + "\n\n## 官方题（" + templates.size() + " 道）\n\n" + official;
    }

    private static String numbered(List<String> points) {
        return IntStream.rangeClosed(1, points.size())
                .mapToObj(i -> i + ". " + points.get(i - 1))
                .collect(Collectors.joining("\n"));
    }

    private static String loadPrompt() {
        try {
            return new ClassPathResource(PROMPT_PATH).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("读取 prompt 失败: " + PROMPT_PATH, e);
        }
    }
}
