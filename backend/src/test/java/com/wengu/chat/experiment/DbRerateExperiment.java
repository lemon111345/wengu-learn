package com.wengu.chat.experiment;

import com.wengu.NoDatabase;
import com.wengu.chat.experiment.RatingSuggestion.Rating;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.llm.dto.LlmResult;
import com.wengu.llm.service.LlmService;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

/**
 * 用作者的真实学习记录离线重评（#148）：对比评分 prompt v3 和 v4，看 AI 是否还系统性地比用户评得低。
 * <p>
 * 数据由 data-private/scripts/export-rated-sessions.mjs 从开发库导出（有 AI 建议、也有用户评分的普通知识点会话），
 * 放在 data-private/experiments/rerate-db-20261201/sessions.json。输入格式和线上的 RatingPrompt.input 一致；
 * v4 多一行“这次是：第一次学习 / 复习”。每个版本每份记录评 RUNS 次。
 * <p>
 * 会真实调用模型（记录数 × 版本数 × RUNS 次）。在 backend 目录下：
 * <pre>
 * .\mvnw.cmd -q spring-boot:test-run "-Dspring-boot.run.main-class=com.wengu.chat.experiment.DbRerateExperiment"
 * </pre>
 */
public class DbRerateExperiment {

    static final List<String> VERSIONS = List.of("v3", "v4", "v5");
    static final int RUNS = 3;
    static final int THREADS = 4;

    private static final Path DIR = Path.of("..", "data-private", "experiments", "rerate-db-20261201");

    /** 导出的一次学习会话。review 为真表示这个知识点之前学过 */
    record Session(long sessionId, long userId, String title, String type, String summary, boolean skipped,
                   boolean review, Rating userRating, Rating aiRating, String promptVersion, List<Msg> messages) {
    }

    record Msg(long id, String role, String content) {
    }

    private final LlmService llm;
    private final String model;
    private final JsonMapper json = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    DbRerateExperiment(LlmService llm, String model) {
        this.llm = llm;
        this.model = model;
    }

    public static void main(String[] args) throws Exception {
        try (ConfigurableApplicationContext context = NoDatabase.start(args)) {
            String model = context.getEnvironment().getProperty("spring.ai.openai.chat.options.model", "unknown");
            new DbRerateExperiment(context.getBean(LlmService.class), model).run();
        }
    }

    void run() throws Exception {
        List<Session> sessions = json.readValue(Files.readString(DIR.resolve("sessions.json")), new TypeReference<>() {
        });
        String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path out = DIR.resolve("run-" + time);
        Files.createDirectories(out);
        System.out.println("模型 " + model + "，" + sessions.size() + " 次学习，版本 " + VERSIONS + "，各 " + RUNS + " 次");

        // 键：会话 id + 版本 + 第几次
        Map<String, RatingSuggestion> results = new ConcurrentHashMap<>();
        Map<String, String> errors = new ConcurrentHashMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<?>> futures = new ArrayList<>();
        for (Session s : sessions) {
            for (String v : VERSIONS) {
                String prompt = LearningChatExperiment.loadPrompt("prompts/rating-suggestion-" + v + ".md");
                String input = input(s, v.equals("v3") ? null : s.review());
                for (int run = 1; run <= RUNS; run++) {
                    String key = s.sessionId() + "/" + v + "/" + run;
                    futures.add(pool.submit(() -> {
                        try {
                            LlmResult<RatingSuggestion> r = llm.call(prompt, input, RatingSuggestion.class,
                                    LearningChatExperiment.RATING_TEMPERATURE);
                            results.put(key, r.content());
                            System.out.println(key + " " + r.content().rating());
                        } catch (RuntimeException e) {
                            errors.put(key, e.toString());
                            System.out.println(key + " 出错 " + e);
                        }
                    }));
                }
            }
        }
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();

        writeCsv(out, sessions, results);
        writeDetails(out, sessions, results, errors);
        Files.writeString(out.resolve("summary.md"), summary(sessions, results, errors), StandardCharsets.UTF_8);
        System.out.println("完成，结果在 " + out.toAbsolutePath().normalize());
    }

    /** 和线上 RatingPrompt.input 相同的格式（v5 上线后线上也带“这次是”这一行）；review 为 null 时不带，即当时 v3 的格式 */
    static String input(Session s, Boolean review) {
        String type = KnowledgePointType.valueOf(s.type()).name() + "（" + KnowledgePointType.valueOf(s.type()).label() + "）";
        String dialogue = s.messages().stream()
                .map(m -> ("ASSISTANT".equals(m.role()) ? "【老师】" : "【学生】") + "\n" + m.content().strip())
                .collect(Collectors.joining("\n\n"));
        String reviewLine = review == null ? "" : "这次是：" + (review ? "复习" : "第一次学习") + "\n";
        return "知识点：" + s.title() + "\n类型：" + type + "\n" + reviewLine + "要点：" + s.summary()
                + "\n\n对话记录：\n\n" + dialogue;
    }

    private void writeCsv(Path out, List<Session> sessions, Map<String, RatingSuggestion> results) throws IOException {
        List<String> header = new ArrayList<>(List.of("会话", "知识点", "复习", "这个我会", "用户评分", "当时的 AI"));
        for (String v : VERSIONS) {
            for (int run = 1; run <= RUNS; run++) {
                header.add(v + " 第 " + run + " 次");
            }
        }
        StringBuilder csv = new StringBuilder(ChatExperimentSupport.BOM).append(ChatExperimentSupport.csvLine(header)).append("\r\n");
        for (Session s : sessions) {
            List<String> row = new ArrayList<>(List.of(String.valueOf(s.sessionId()), s.title(), s.review() ? "是" : "否",
                    s.skipped() ? "是" : "否", s.userRating().name(), s.aiRating().name()));
            for (String v : VERSIONS) {
                for (int run = 1; run <= RUNS; run++) {
                    RatingSuggestion r = results.get(s.sessionId() + "/" + v + "/" + run);
                    row.add(r == null ? "出错" : r.rating().name());
                }
            }
            csv.append(ChatExperimentSupport.csvLine(row)).append("\r\n");
        }
        Files.writeString(out.resolve("ratings.csv"), csv, StandardCharsets.UTF_8);
    }

    private void writeDetails(Path out, List<Session> sessions, Map<String, RatingSuggestion> results,
                              Map<String, String> errors) throws IOException {
        StringBuilder md = new StringBuilder("# 离线重评明细（#148）\n");
        for (Session s : sessions) {
            md.append("\n## ").append(s.title()).append("（会话 ").append(s.sessionId()).append("）\n\n- ")
                    .append(s.review() ? "复习" : "第一次学习").append(s.skipped() ? "，这个我会" : "")
                    .append("；用户评分 ").append(s.userRating()).append("，当时的 AI ").append(s.aiRating()).append('\n');
            for (String v : VERSIONS) {
                for (int run = 1; run <= RUNS; run++) {
                    String key = s.sessionId() + "/" + v + "/" + run;
                    RatingSuggestion r = results.get(key);
                    md.append("\n### ").append(v).append(" 第 ").append(run).append(" 次：")
                            .append(r == null ? "出错\n\n" + errors.get(key) + "\n" : r.rating() + "\n\n" + r.analysis() + "\n");
                }
            }
        }
        Files.writeString(out.resolve("details.md"), md, StandardCharsets.UTF_8);
    }

    /** 每个版本：和用户一致、比用户低、比用户高的次数，全部 / 第一次学习 / 复习分开；以及评分分布和同一记录几次结果是否一致 */
    String summary(List<Session> sessions, Map<String, RatingSuggestion> results, Map<String, String> errors) {
        StringBuilder md = new StringBuilder("# 离线重评汇总（#148）\n\n- 模型：" + model + "\n- 记录：" + sessions.size()
                + " 次（第一次学习 " + sessions.stream().filter(s -> !s.review()).count() + "，复习 "
                + sessions.stream().filter(Session::review).count() + "）\n- 每个版本每份记录 " + RUNS + " 次，出错 "
                + errors.size() + " 次\n\n| 版本 | 范围 | 评了 | 和用户一致 | 比用户低 | 比用户高 | 忘了 / 困难 / 良好 / 简单 |\n| --- | --- | --- | --- | --- | --- | --- |\n");
        for (String v : VERSIONS) {
            for (String scope : List.of("全部", "第一次学习", "复习")) {
                int total = 0, same = 0, lower = 0, higher = 0;
                int[] dist = new int[5];
                for (Session s : sessions) {
                    if (scope.equals("第一次学习") && s.review() || scope.equals("复习") && !s.review()) {
                        continue;
                    }
                    for (int run = 1; run <= RUNS; run++) {
                        RatingSuggestion r = results.get(s.sessionId() + "/" + v + "/" + run);
                        if (r == null) {
                            continue;
                        }
                        total++;
                        dist[r.rating().number]++;
                        int diff = r.rating().number - s.userRating().number;
                        if (diff == 0) same++;
                        else if (diff < 0) lower++;
                        else higher++;
                    }
                }
                md.append("| ").append(v).append(" | ").append(scope).append(" | ").append(total).append(" | ")
                        .append(pct(same, total)).append(" | ").append(pct(lower, total)).append(" | ")
                        .append(pct(higher, total)).append(" | ").append(dist[1]).append(" / ").append(dist[2])
                        .append(" / ").append(dist[3]).append(" / ").append(dist[4]).append(" |\n");
            }
        }
        md.append("\n当时线上的 AI 建议（v3）和用户评分：");
        long sameAtTheTime = sessions.stream().filter(s -> s.aiRating() == s.userRating()).count();
        long lowerAtTheTime = sessions.stream().filter(s -> s.aiRating().number < s.userRating().number).count();
        md.append("一致 ").append(sameAtTheTime).append("，AI 低 ").append(lowerAtTheTime).append("，AI 高 ")
                .append(sessions.size() - sameAtTheTime - lowerAtTheTime).append("（共 ").append(sessions.size()).append("）\n");

        md.append("\n同一份记录 ").append(RUNS).append(" 次结果都一样的比例：");
        for (String v : VERSIONS) {
            long stable = sessions.stream().filter(s -> {
                List<Rating> rs = new ArrayList<>();
                for (int run = 1; run <= RUNS; run++) {
                    RatingSuggestion r = results.get(s.sessionId() + "/" + v + "/" + run);
                    if (r == null) {
                        return false;
                    }
                    rs.add(r.rating());
                }
                return rs.stream().distinct().count() == 1;
            }).count();
            md.append(v).append(" ").append(stable).append("/").append(sessions.size()).append("；");
        }
        return md.append('\n').toString();
    }

    private static String pct(int n, int total) {
        return total == 0 ? "0" : n + "（" + Math.round(n * 100.0 / total) + "%）";
    }
}
