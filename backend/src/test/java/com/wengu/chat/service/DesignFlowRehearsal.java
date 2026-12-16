package com.wengu.chat.service;

import com.wengu.NoDatabase;
import com.wengu.chat.dto.RatingSuggestionResult;
import com.wengu.chat.entity.Marker;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.StudyMaterial;
import com.wengu.llm.dto.ChatTurn;
import com.wengu.llm.service.LlmException;
import com.wengu.llm.service.LlmOutputParseException;
import com.wengu.llm.service.LlmService;
import com.wengu.review.fsrs.Rating;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 系统设计题学法的预演（#179），分两部分，结果写入 data-private/experiments/design-flow-时间戳/：
 * <ol>
 *   <li>流程：模型扮演一知半解的学生，data-private/samples/design-kps.json 中的 6 道设计题，用面试版 v5 和设计题的
 *   design-v1 各学一遍，design-v1 再复习一遍（带上第一次的评分建议和问过的问题）。看流程走不走得通、讲得够不够；</li>
 *   <li>评分：design-answers.json 中写好的作答（常见方案、另一种合理方案、有硬伤、只堆名词），走“这个我会”，
 *   老师照常收尾，再用普通题的评分 v5 和设计题的评分 v1 各评 RUNS 次。看换一种说得通的方案会不会被降档。</li>
 * </ol>
 * 类名不以 Test 结尾，平时的测试不会运行它。会真实调用模型、产生费用（约 250 次调用）。在 backend 目录下：
 * <pre>
 * .\mvnw.cmd -q spring-boot:test-run "-Dspring-boot.run.main-class=com.wengu.chat.service.DesignFlowRehearsal"
 * </pre>
 * 加参数 ratings 只跑第二部分，flows 只跑第一部分（-Dspring-boot.run.arguments=ratings）。
 */
public class DesignFlowRehearsal {

    private static final Path DATA = Path.of("..", "data-private");

    /** 目标 4 次：大致思路、取舍、出问题时、完整作答；留一次余量，和普通题“目标 3 次、上限 4 次”的做法一样 */
    private static final int MAX_ANSWERS = 5;

    /**
     * 复习目标 2～3 次，上限就是 3 次：第 2 次回答后程序会提示老师要求完整作答。上限和第一次学习一样是 5 次时，
     * 这句提示正常触发不到，老师自己要求完整作答，36 段复习漏了 3 段标记
     */
    private static final int MAX_REVIEW_ANSWERS = 3;

    private static final String CHAT_PROMPT = "prompts/design-learning-chat-v1.md";
    private static final String RATING_PROMPT = "prompts/design-rating-suggestion-v1.md";

    private static final int RUNS = 3;
    private static final int THREADS = 6;
    private static final int MAX_ATTEMPTS = 4;

    /** 复习时的上次评分，只影响第一条消息里的一句话 */
    private static final Rating LAST_RATING = Rating.HARD;

    record Kp(long id, String title, String summary, List<String> sourceQuestions) {

        StudyMaterial material() {
            return new StudyMaterial(id, title, KnowledgePointType.SYSTEM_DESIGN, summary, sourceQuestions);
        }
    }

    /** 写好的作答。expected 是人定的、合理的评分范围 */
    record Answer(long kpId, String kind, String expected, String answer) {
    }

    private final LlmService llm;
    private final InterviewFlowRehearsal rehearsal;
    private final Path outputDir;
    private final JsonMapper json = JsonMapper.builder().build();

    DesignFlowRehearsal(LlmService llm) {
        this.llm = llm;
        this.rehearsal = new InterviewFlowRehearsal(llm);
        String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        this.outputDir = DATA.resolve("experiments/design-flow-" + time);
    }

    public static void main(String[] args) throws Exception {
        List<String> parts = List.of(args);
        try (ConfigurableApplicationContext context = NoDatabase.start(new String[0])) {
            DesignFlowRehearsal experiment = new DesignFlowRehearsal(context.getBean(LlmService.class));
            Files.createDirectories(experiment.outputDir);
            if (!parts.contains("ratings")) {
                experiment.runFlows();
            }
            if (!parts.contains("flows")) {
                experiment.runRatings();
            }
            System.out.println("完成，结果在 " + experiment.outputDir.toAbsolutePath().normalize());
        }
    }

    // ---- 第一部分：流程 ----

    private record FlowResult(Kp kp, List<InterviewFlowRehearsal.Flow> flows, List<RatingSuggestionResult> ratings) {
    }

    private void runFlows() throws Exception {
        List<FlowResult> results = inParallel(kps().stream().<Callable<FlowResult>>map(kp -> () -> flows(kp)).toList());

        StringBuilder summary = new StringBuilder("""
                # 设计题学法预演：流程

                | 题目 | 流程 | 回答次数 | 老师每条字数 | 完整作答 | 收尾 | 参考答法在最后 | 评分建议 |
                | --- | --- | --- | --- | --- | --- | --- | --- |
                """);
        StringBuilder transcripts = new StringBuilder("# 对话记录\n");
        for (FlowResult r : results) {
            transcripts.append("\n## ").append(r.kp().title()).append("\n\n要点：").append(r.kp().summary()).append("\n");
            for (int i = 0; i < r.flows().size(); i++) {
                InterviewFlowRehearsal.Flow f = r.flows().get(i);
                RatingSuggestionResult rating = r.ratings().get(i);
                summary.append("| ").append(r.kp().title()).append(" | ").append(f.label()).append(" | ")
                        .append(f.answers()).append(" | ").append(f.replyLengths()).append(" | ")
                        .append(restateCheck(f.transcript())).append(" | ")
                        .append(f.ended() ? "有" : "**没有**").append(" | ")
                        .append(InterviewFlowRehearsal.referenceAnswerCheck(f.referenceAnswer())).append(" | ")
                        .append(rating.rating()).append(" |\n");
                transcripts.append("\n### ").append(f.label()).append("\n").append(f.transcript()).append("\n")
                        .append(describe(rating)).append("\n");
            }
        }
        Files.writeString(outputDir.resolve("flows.md"), summary, StandardCharsets.UTF_8);
        Files.writeString(outputDir.resolve("transcripts.md"), transcripts, StandardCharsets.UTF_8);
    }

    /** 一道题：v5 学一遍、design-v1 学一遍，再按 design-v1 这次的评分建议复习一遍 */
    private FlowResult flows(Kp kp) {
        StudyMaterial material = kp.material();
        String design = LearningChatPrompt.load(CHAT_PROMPT);
        String kickoff = LearningChatPrompt.kickoff(material);

        InterviewFlowRehearsal.Flow normal = rehearsal.flow("v5 第一次学习", LearningChatPrompt.system(), kickoff,
                LearningChatPrompt.MAX_ANSWERS);
        InterviewFlowRehearsal.Flow first = rehearsal.flow("design-v1 第一次学习", design, kickoff, MAX_ANSWERS);
        RatingSuggestionResult firstRating = rate(RATING_PROMPT, material, false, first.transcript());

        LearningChatPrompt.Review review = new LearningChatPrompt.Review(1, LAST_RATING,
                LearningChatPrompt.askedQuestions(teacherQuestions(first.transcript())), orEmpty(firstRating.weakPoints()));
        InterviewFlowRehearsal.Flow second = rehearsal.flow("design-v1 复习", design,
                LearningChatPrompt.kickoff(material, review), MAX_REVIEW_ANSWERS);
        return new FlowResult(kp, List.of(normal, first, second), List.of(
                rate(null, material, false, normal.transcript()),
                firstRating,
                rate(RATING_PROMPT, material, true, second.transcript())));
    }

    /** 老师的回复，按先后 */
    private static List<String> teacherReplies(String transcript) {
        List<String> replies = new ArrayList<>();
        for (String part : transcript.split("\n(?=【(?:老师|学生)】\n)")) {
            String text = part.strip();
            if (text.startsWith("【老师】")) {
                replies.add(text.substring("【老师】".length()).strip());
            }
        }
        return replies;
    }

    /** 去掉要求完整作答和收尾的，和 ChatService.review 取“以前问过的问题”的做法一样 */
    private static List<String> teacherQuestions(String transcript) {
        return teacherReplies(transcript).stream()
                .filter(r -> !r.contains(Marker.RESTATE.text()) && !r.contains(Marker.END.text()))
                .toList();
    }

    /**
     * 【完整作答】只能出现在收尾的前一条；写在那一条的哪个位置都行，MarkerFilter 会识别并去掉。只看“出现过没有”不够：
     * 模型有一次在复习的开场里写出了自己的思考，带着这个标记，页面会提前切换到完整作答。
     */
    private static String restateCheck(String transcript) {
        List<String> replies = teacherReplies(transcript);
        List<Integer> at = IntStream.range(0, replies.size())
                .filter(i -> replies.get(i).contains(Marker.RESTATE.text())).boxed().toList();
        if (at.isEmpty()) {
            return "**没有**";
        }
        return at.equals(List.of(replies.size() - 2)) ? "有" : "**位置不对：第 " + at.stream().map(i -> String.valueOf(i + 1)).collect(Collectors.joining("、")) + " 条**";
    }

    // ---- 第二部分：评分 ----

    private record RatingResult(Kp kp, Answer answer, String transcript, List<RatingSuggestionResult> normal,
                                List<RatingSuggestionResult> design) {
    }

    private void runRatings() throws Exception {
        List<Kp> kps = kps();
        List<Answer> answers = read("samples/design-answers.json", new TypeReference<>() {
        });
        List<RatingResult> results = inParallel(answers.stream().<Callable<RatingResult>>map(a -> () -> {
            Kp kp = kps.stream().filter(k -> k.id() == a.kpId()).findFirst().orElseThrow();
            return ratings(kp, a);
        }).toList());

        StringBuilder summary = new StringBuilder("""
                # 设计题学法预演：评分

                | 题目 | 作答 | 合理的范围 | 普通题评分 v5 | 设计题评分 v1 |
                | --- | --- | --- | --- | --- |
                """);
        StringBuilder details = new StringBuilder("# 评分明细\n");
        for (RatingResult r : results) {
            summary.append("| ").append(r.kp().title()).append(" | ").append(r.answer().kind()).append(" | ")
                    .append(r.answer().expected()).append(" | ").append(ratingsOf(r.normal())).append(" | ")
                    .append(ratingsOf(r.design())).append(" |\n");
            details.append("\n## ").append(r.kp().title()).append("：").append(r.answer().kind()).append("\n")
                    .append(r.transcript()).append("\n\n### 普通题评分 v5\n");
            r.normal().forEach(x -> details.append(describe(x)).append("\n"));
            details.append("\n### 设计题评分 v1\n");
            r.design().forEach(x -> details.append(describe(x)).append("\n"));
        }
        Files.writeString(outputDir.resolve("ratings.md"), summary, StandardCharsets.UTF_8);
        Files.writeString(outputDir.resolve("ratings-details.md"), details, StandardCharsets.UTF_8);
    }

    /** 老师开场 → 学生选“这个我会” → 老师要求完整作答 → 写好的作答 → 老师收尾，再用两种评分 prompt 评 */
    private RatingResult ratings(Kp kp, Answer answer) {
        StudyMaterial material = kp.material();
        String design = LearningChatPrompt.load(CHAT_PROMPT);
        List<ChatTurn> history = new ArrayList<>(List.of(ChatTurn.user(LearningChatPrompt.kickoff(material))));
        StringBuilder text = new StringBuilder();
        teacher(design, history, text);
        history.add(ChatTurn.user(LearningChatPrompt.SKIP_MESSAGE + "\n\n" + LearningChatPrompt.SKIP_NOTE));
        text.append("\n【学生】\n").append(LearningChatPrompt.SKIP_MESSAGE).append("\n");
        teacher(design, history, text);
        history.add(ChatTurn.user(answer.answer()));
        text.append("\n【学生】\n").append(answer.answer()).append("\n");
        teacher(design, history, text);

        List<RatingSuggestionResult> normal = new ArrayList<>();
        List<RatingSuggestionResult> designed = new ArrayList<>();
        for (int i = 0; i < RUNS; i++) {
            normal.add(rate(null, material, false, text.toString()));
            designed.add(rate(RATING_PROMPT, material, false, text.toString()));
        }
        System.out.println(kp.title() + " " + answer.kind() + " v5 " + ratingsOf(normal) + " / design " + ratingsOf(designed));
        return new RatingResult(kp, answer, text.toString(), normal, designed);
    }

    private void teacher(String system, List<ChatTurn> history, StringBuilder text) {
        String reply = rehearsal.chat(system, history, LearningChatPrompt.TEMPERATURE).strip();
        history.add(ChatTurn.assistant(reply));
        text.append("\n【老师】\n").append(reply).append("\n");
    }

    /**
     * 评分建议。输入格式和线上的 RatingPrompt.input 一致，标记也和线上一样去掉。
     *
     * @param promptPath 评分 prompt；为 null 时用线上普通题的
     */
    private RatingSuggestionResult rate(String promptPath, StudyMaterial material, boolean review, String transcript) {
        String system = promptPath == null ? RatingPrompt.system() : LearningChatPrompt.load(promptPath);
        String dialogue = transcript.replace(Marker.RESTATE.text(), "").replace(Marker.END.text(), "").strip();
        return llm.call(system, RatingPrompt.input(material, review, List.of()) + dialogue,
                RatingSuggestionResult.class, RatingPrompt.TEMPERATURE).content();
    }

    private static String ratingsOf(List<RatingSuggestionResult> results) {
        return results.stream().map(r -> String.valueOf(r.rating())).collect(Collectors.joining(" "));
    }

    private static String describe(RatingSuggestionResult r) {
        return "\n- **" + r.rating() + "** " + r.analysis()
                + "\n- 没掌握的：" + orEmpty(r.weakPoints()) + "\n- 范围外的缺口：" + orEmpty(r.outOfScopeGaps());
    }

    private static List<String> orEmpty(List<String> list) {
        return list == null ? List.of() : list;
    }

    private List<Kp> kps() throws IOException {
        return read("samples/design-kps.json", new TypeReference<>() {
        });
    }

    private <T> T read(String path, TypeReference<T> type) throws IOException {
        return json.readValue(Files.readString(DATA.resolve(path), StandardCharsets.UTF_8), type);
    }

    /** 并行跑，结果按原来的顺序 */
    private static <T> List<T> inParallel(List<Callable<T>> tasks) throws Exception {
        List<Callable<T>> retried = tasks.stream().<Callable<T>>map(task -> () -> withRetry(task)).toList();
        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            List<T> results = new ArrayList<>();
            for (Future<T> f : pool.invokeAll(retried)) {
                results.add(f.get());
            }
            return results;
        }
    }

    /** 一次要跑两百多次调用，中间断一次网、或者返回一次不合法的 JSON，不该全部白跑：这一道题从头再来 */
    private static <T> T withRetry(Callable<T> task) throws Exception {
        for (int attempt = 1; ; attempt++) {
            try {
                return task.call();
            } catch (LlmException | LlmOutputParseException e) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw e;
                }
                System.out.println("第 " + attempt + " 次失败，重试：" + e.getMessage());
            }
        }
    }
}
