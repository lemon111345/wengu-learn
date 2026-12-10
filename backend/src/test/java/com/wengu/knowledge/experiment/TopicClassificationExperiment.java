package com.wengu.knowledge.experiment;

import com.wengu.NoDatabase;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.service.SkillClassifier;
import com.wengu.knowledge.service.TopicClassifier;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.dto.Topic;
import com.wengu.skill.service.SkillService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;

/**
 * 主题分类的小实验（#157，决策 058）：在作者的知识点上，按技能分组跑一遍分主题，随机抽 50 个给作者核对，
 * 要改的超过 8 个就先调主题说明或 prompt；某个技能“没分主题”超过 1/5，回头改这个技能的主题列表；
 * “总览”占了一个技能的大半，说明模型把它当成了兜底，改 prompt。会真实调用模型、产生费用，默认跳过：
 * <pre>
 * .\mvnw.cmd test "-Dtest=TopicClassificationExperiment" "-Dllm.experiment=true" "-Ddata.private=C:/.../data-private"
 * </pre>
 * 输入是 data-private/samples/topic-classification/knowledge-points.json：[{id, type, title, summary, skill}]，
 * skill 是知识点的主技能（从开发库导出，或者用技能分类实验的结果）。不连数据库。
 * 结果写入 data-private/experiments/topic-classification-时间戳-模型名/：result.json 和 sample.md。
 * 抽样的随机种子由 -Dtopic.seed 指定，默认 157。
 */
@SpringBootTest(properties = {NoDatabase.PROPERTY, NoDatabase.LAZY_PROPERTY, NoDatabase.NO_RECOVERY_PROPERTY})
@EnabledIfSystemProperty(named = "llm.experiment", matches = "true")
class TopicClassificationExperiment {

    private static final int BATCH_SIZE = 40;

    private static final int SAMPLE_SIZE = 50;

    private final JsonMapper json = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    @Autowired
    private TopicClassifier classifier;

    @Autowired
    private SkillService skillService;

    @Value("${spring.ai.openai.chat.options.model}")
    private String model;

    /** 导出的一个知识点和它的主技能 */
    record Exported(long id, KnowledgePointType type, String title, String summary, String skill) {
    }

    /** 一个知识点的分类结果；topic 为 null 表示模型漏了 */
    record Classified(long id, String type, String title, String skill, String skillName, String topic,
                      String topicName) {
    }

    @Test
    void 给作者的知识点分主题() throws IOException {
        Path data = Path.of(System.getProperty("data.private", "../data-private"));
        List<Exported> all = List.of(json.readValue(
                Files.readString(data.resolve("samples/topic-classification/knowledge-points.json")), Exported[].class));
        // 只有官方技能有主题；按技能分组，组内保持原来的顺序
        Map<String, List<Exported>> bySkill = all.stream()
                .filter(kp -> skillService.exists(kp.skill()))
                .collect(Collectors.groupingBy(Exported::skill, LinkedHashMap::new, Collectors.toList()));

        Map<Long, String> assigned = new LinkedHashMap<>();
        int requests = 0;
        long started = System.currentTimeMillis();
        for (Map.Entry<String, List<Exported>> entry : bySkill.entrySet()) {
            Skill skill = skillService.find(entry.getKey()).orElseThrow();
            List<SkillClassifier.Candidate> candidates = entry.getValue().stream()
                    .map(kp -> new SkillClassifier.Candidate(kp.id(), kp.type(), kp.title(), kp.summary()))
                    .toList();
            for (int from = 0; from < candidates.size(); from += BATCH_SIZE) {
                assigned.putAll(classifier.classify(skill,
                        candidates.subList(from, Math.min(from + BATCH_SIZE, candidates.size()))));
                requests++;
            }
        }
        long seconds = (System.currentTimeMillis() - started) / 1000;

        List<Classified> results = bySkill.values().stream()
                .flatMap(List::stream)
                .map(kp -> {
                    Skill skill = skillService.find(kp.skill()).orElseThrow();
                    String topic = assigned.get(kp.id());
                    return new Classified(kp.id(), kp.type().label(), kp.title(), skill.slug(), skill.name(), topic,
                            topicName(skill, topic));
                })
                .toList();

        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path dir = data.resolve("experiments/topic-classification-" + stamp + "-" + model.replaceAll("[^\\w.-]", "_"));
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("result.json"), json.writeValueAsString(results), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("sample.md"),
                report(results, all.size(), bySkill.size(), requests, seconds), StandardCharsets.UTF_8);
        System.out.println("结果写在 " + dir.toAbsolutePath());
    }

    private static String topicName(Skill skill, String topic) {
        if (topic == null) {
            return "（漏了）";
        }
        return skill.topics().stream().filter(t -> t.slug().equals(topic)).map(Topic::name).findFirst()
                .orElse("没分主题");
    }

    private String report(List<Classified> results, int total, int skills, int requests, long seconds) {
        StringBuilder out = new StringBuilder();
        out.append("# 主题分类的小实验\n\n");
        out.append("- 模型：").append(model).append("，prompt ").append(TopicClassifier.PROMPT_VERSION).append('\n');
        out.append("- 知识点 ").append(total).append(" 个，其中 ").append(results.size()).append(" 个的主技能是官方技能，分在 ")
                .append(skills).append(" 个技能里；").append(requests).append(" 次请求，用时 ").append(seconds).append(" 秒\n");
        out.append("- 模型漏掉的：").append(results.stream().filter(r -> r.topic() == null).count()).append(" 个\n\n");

        out.append("## 各技能的主题\n\n“没分主题”超过 1/5、或“总览”占了大半的，标 ⚠。\n\n");
        Map<String, List<Classified>> bySkill = results.stream()
                .collect(Collectors.groupingBy(Classified::skillName, LinkedHashMap::new, Collectors.toList()));
        bySkill.forEach((skillName, rows) -> {
            Skill skill = skillService.find(rows.getFirst().skill()).orElseThrow();
            long none = rows.stream().filter(r -> "没分主题".equals(r.topicName())).count();
            long overview = rows.stream().filter(r -> skill.topics().getFirst().slug().equals(r.topic())).count();
            boolean warn = none * 5 > rows.size() || overview * 2 > rows.size();
            out.append("### ").append(skillName).append("（").append(rows.size()).append("）")
                    .append(warn ? " ⚠" : "").append("\n\n");
            Map<String, Long> counts = rows.stream()
                    .collect(Collectors.groupingBy(Classified::topicName, LinkedHashMap::new, Collectors.counting()));
            List<String> order = new ArrayList<>(skill.topics().stream().map(Topic::name).toList());
            order.add("没分主题");
            order.add("（漏了）");
            out.append(order.stream().filter(counts::containsKey).map(name -> name + " " + counts.get(name))
                    .collect(Collectors.joining(" · "))).append("\n\n");
        });

        List<Classified> candidates = new ArrayList<>(results);
        Collections.shuffle(candidates, new Random(Long.getLong("topic.seed", 157)));
        out.append("## 随机抽的 ").append(SAMPLE_SIZE).append(" 个\n\n");
        out.append("“对吗”一栏：对的留空，不对的写应该放进哪个主题（或“没分主题”）。\n\n");
        out.append("| # | 标题 | 技能 | 分到 | 对吗 |\n| --- | --- | --- | --- | --- |\n");
        List<Classified> sample = candidates.subList(0, Math.min(SAMPLE_SIZE, candidates.size()));
        for (int i = 0; i < sample.size(); i++) {
            Classified r = sample.get(i);
            out.append("| ").append(i + 1).append(" | ").append(r.title().replace("|", "\\|")).append(" | ")
                    .append(r.skillName()).append(" | ").append(r.topicName()).append(" |  |\n");
        }

        out.append("\n## 分到“没分主题”的全部\n\n");
        results.stream().filter(r -> "没分主题".equals(r.topicName()))
                .forEach(r -> out.append("- ").append(r.skillName()).append("：").append(r.title()).append('\n'));
        return out.toString();
    }
}
