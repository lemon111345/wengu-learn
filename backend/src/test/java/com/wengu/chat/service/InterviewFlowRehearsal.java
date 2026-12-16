package com.wengu.chat.service;

import com.wengu.NoDatabase;
import com.wengu.chat.entity.Marker;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.StudyMaterial;
import com.wengu.llm.dto.ChatTurn;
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

/**
 * 面试版学习流程的预演（#149）：作者真人试学之前，先让模型扮演学生，用学习对话 v4 和 v5 各走一遍
 * data-private/samples/chat-kps.json 中的知识点（v5 另走一遍复习），对比回答次数、老师每条回复的字数，
 * 检查是否先完整作答再收尾、参考答法是否在收尾的最后（答案页从“参考答法”切到结尾，决策 047）。
 * 只用来发现 prompt 明显的问题，时长和“够不够应付面试”要靠真人试学。
 * <p>
 * 放在 chat.service 包里，才能直接用 LearningChatPrompt 中包内可见的函数；类名不以 Test 结尾，平时的测试不会运行它。
 * 会真实调用模型、产生费用（约 150 次调用）。在 backend 目录下：
 * <pre>
 * .\mvnw.cmd -q spring-boot:test-run "-Dspring-boot.run.main-class=com.wengu.chat.service.InterviewFlowRehearsal"
 * </pre>
 * 结果写入 data-private/experiments/interview-flow-时间戳/。
 */
public class InterviewFlowRehearsal {

    private static final Path DATA = Path.of("..", "data-private");
    private static final Path KNOWLEDGE_POINTS = DATA.resolve("samples/chat-kps.json");

    /** v4 是上线前的版本，回答上限 8 次；v5 是面试版，4 次 */
    private static final String V4_PROMPT = "prompts/learning-chat-v4.md";
    private static final int V4_MAX_ANSWERS = 8;

    /** 扮演学生：听说过、一知半解。第一次学习和复习共用 */
    private static final String STUDENT_PROMPT = """
            你在扮演一名正在准备 Java 后端面试的学生，正在和老师学习一个知识点。你对它一知半解：听说过，能说出一部分，但讲不清原因。
            - 回答老师的问题时用一到三句话，大约一半能答对，其余有遗漏或说错；完全不会的直接说“不知道”。
            - 老师讲解之后，你能理解大部分，但不会把每个细节都记住。
            - 老师要求完整作答时，用四到六句话回答，漏掉一两个要点。
            - 只输出学生说的话，不要解释你在扮演。""";

    record Kp(String title, KnowledgePointType type, String summary, List<String> sourceQuestions, String note) {
    }

    /** 一段对话的结果 */
    record Flow(String label, int answers, List<Integer> replyLengths, boolean restated, boolean ended,
                String referenceAnswer, String transcript) {
    }

    private final LlmService llm;
    private final Path outputDir;

    InterviewFlowRehearsal(LlmService llm) {
        this.llm = llm;
        String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        this.outputDir = DATA.resolve("experiments/interview-flow-" + time);
    }

    public static void main(String[] args) throws IOException {
        try (ConfigurableApplicationContext context = NoDatabase.start(args)) {
            new InterviewFlowRehearsal(context.getBean(LlmService.class)).run();
        }
    }

    void run() throws IOException {
        List<Kp> kps = JsonMapper.builder().build().readValue(
                Files.readString(KNOWLEDGE_POINTS, StandardCharsets.UTF_8), new TypeReference<>() {
                });
        Files.createDirectories(outputDir);
        String v4 = LearningChatPrompt.load(V4_PROMPT);
        String v5 = LearningChatPrompt.system();

        StringBuilder summary = new StringBuilder("""
                # 面试版流程预演（#149）

                | 知识点 | 流程 | 回答次数 | 老师每条字数 | 完整作答 | 收尾 | 参考答法在最后 |
                | --- | --- | --- | --- | --- | --- | --- |
                """);
        StringBuilder transcripts = new StringBuilder("# 对话记录\n");
        for (Kp kp : kps) {
            StudyMaterial material = new StudyMaterial(0, kp.title(), kp.type(), kp.summary(), kp.sourceQuestions());
            String firstKickoff = LearningChatPrompt.kickoff(material);
            String reviewKickoff = LearningChatPrompt.kickoff(material,
                    new LearningChatPrompt.Review(1, Rating.HARD, List.of(), List.of()));
            List<Flow> flows = List.of(
                    flow("v4 第一次学习", v4, firstKickoff, V4_MAX_ANSWERS),
                    flow("v5 第一次学习", v5, firstKickoff, LearningChatPrompt.MAX_ANSWERS),
                    flow("v5 复习", v5, reviewKickoff, LearningChatPrompt.MAX_ANSWERS));
            transcripts.append("\n## ").append(kp.title()).append("\n");
            for (Flow f : flows) {
                summary.append("| ").append(kp.title()).append(" | ").append(f.label()).append(" | ").append(f.answers())
                        .append(" | ").append(f.replyLengths()).append(" | ").append(f.restated() ? "有" : "**没有**")
                        .append(" | ").append(f.ended() ? "有" : "**没有**").append(" | ")
                        .append(referenceAnswerCheck(f.referenceAnswer())).append(" |\n");
                transcripts.append("\n### ").append(f.label()).append("\n").append(f.transcript());
            }
            Files.writeString(outputDir.resolve("summary.md"), summary, StandardCharsets.UTF_8);
            Files.writeString(outputDir.resolve("transcripts.md"), transcripts, StandardCharsets.UTF_8);
        }
        System.out.println("完成，结果在 " + outputDir.toAbsolutePath().normalize());
    }

    /** 参考答法切得出来、后面没有混进接着问的提示 */
    static String referenceAnswerCheck(String answer) {
        if (answer == null) {
            return "**切不出**";
        }
        return answer.contains("接着问") || answer.contains("追问") ? "**混进了追问**" : "是";
    }

    /** 一整段对话：老师和学生都由模型扮演；轮数提示和正式代码一样（LearningChatPrompt.turnNote）。DesignFlowRehearsal 也用它 */
    Flow flow(String label, String system, String kickoff, int maxAnswers) {
        StringBuilder text = new StringBuilder();
        List<ChatTurn> teacherView = new ArrayList<>(List.of(ChatTurn.user(kickoff)));
        List<ChatTurn> studentView = new ArrayList<>();
        List<Integer> lengths = new ArrayList<>();
        boolean restated = false;
        String last = "";
        int answers = 0;
        while (true) {
            String reply = chat(system, teacherView, LearningChatPrompt.TEMPERATURE).strip();
            // 老师的第一条不可能是要求完整作答，误带的标记由程序去掉（#179：设计题的复习开场偶尔会带上）
            if (answers == 0 && reply.contains(Marker.RESTATE.text())) {
                System.out.println(label + " 开场误带【完整作答】，已去掉");
                reply = reply.replace(Marker.RESTATE.text(), "").strip();
            }
            teacherView.add(ChatTurn.assistant(reply));
            lengths.add(reply.length());
            last = reply;
            text.append("\n【老师】\n").append(reply).append("\n");
            restated |= reply.contains(Marker.RESTATE.text());
            if (reply.contains(Marker.END.text()) || answers >= maxAnswers) {
                break;
            }
            // 学生看到的对话：老师是对方（user），自己是 assistant
            studentView.add(ChatTurn.user(reply.replace(Marker.RESTATE.text(), "（请完整作答）")));
            String answer = chat(STUDENT_PROMPT, studentView, 0.9).strip();
            studentView.add(ChatTurn.assistant(answer));
            answers++;
            text.append("\n【学生】\n").append(answer).append("\n");
            String note = LearningChatPrompt.turnNote(answers, maxAnswers);
            teacherView.add(ChatTurn.user(note == null ? answer : answer + "\n\n" + note));
            System.out.println(label + " " + kickoff.lines().findFirst().orElse("") + " 第 " + answers + " 次回答");
        }
        boolean ended = last.contains(Marker.END.text());
        String closing = last.replace(Marker.END.text(), "").strip();
        return new Flow(label, answers, lengths, restated, ended,
                ended ? ReferenceAnswers.extract(closing) : null, text.toString());
    }

    String chat(String system, List<ChatTurn> history, double temperature) {
        List<String> parts = llm.stream(system, history, temperature).collectList().block();
        return parts == null ? "" : String.join("", parts);
    }
}
