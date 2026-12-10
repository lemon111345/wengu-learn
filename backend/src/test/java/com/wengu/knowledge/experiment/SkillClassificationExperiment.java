package com.wengu.knowledge.experiment;

import com.wengu.NoDatabase;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.service.SkillClassifier;
import com.wengu.skill.dto.Skill;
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
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 技能分类的小实验（#140，决策 049 第 5 节）：在作者的知识点上跑一遍分类，随机抽 50 个给作者核对，
 * 要改的超过 5 个就先调技能说明或 prompt。会真实调用模型、产生费用，默认跳过：
 * <pre>
 * .\mvnw.cmd test "-Dtest=SkillClassificationExperiment" "-Dllm.experiment=true" "-Ddata.private=C:/.../data-private"
 * </pre>
 * 输入是 data-private/samples/skill-classification/knowledge-points.json：从开发库导出的 [{id, type, title, summary}]，
 * 不连数据库，调了 prompt 可以反复跑，不会在库里留下要清理的数据。
 * 结果写入 data-private/experiments/skill-classification-时间戳-模型名/：
 * <ul>
 *   <li>result.json：每个知识点分到的技能</li>
 *   <li>sample.md：随机抽的 50 个（不含按规则归项目经历的），留一列给作者填对错；还有各技能的数量</li>
 * </ul>
 * 抽样的随机种子由 -Dskill.seed 指定，默认 140，同一份输入每次抽到同样的 50 个，方便调 prompt 后对比。
 */
@SpringBootTest(properties = {NoDatabase.PROPERTY, NoDatabase.LAZY_PROPERTY, NoDatabase.NO_RECOVERY_PROPERTY})
@EnabledIfSystemProperty(named = "llm.experiment", matches = "true")
class SkillClassificationExperiment {

    private static final int BATCH_SIZE = 40;

    private static final int SAMPLE_SIZE = 50;

    private final JsonMapper json = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    @Autowired
    private SkillClassifier classifier;

    @Autowired
    private SkillService skillService;

    @Value("${spring.ai.openai.chat.options.model}")
    private String model;

    /** 导出的一个知识点 */
    record Exported(long id, KnowledgePointType type, String title, String summary) {
    }

    /** 一个知识点的分类结果；skill 为 null 表示模型漏了 */
    record Classified(long id, String type, String title, String skill, String skillName) {
    }

    @Test
    void 给作者的知识点分技能() throws IOException {
        Path data = Path.of(System.getProperty("data.private", "../data-private"));
        List<Exported> all = List.of(json.readValue(
                Files.readString(data.resolve("samples/skill-classification/knowledge-points.json")), Exported[].class));
        List<Exported> byModel = all.stream().filter(kp -> kp.type() != KnowledgePointType.EXPERIENCE).toList();

        Map<Long, String> assigned = new LinkedHashMap<>();
        long started = System.currentTimeMillis();
        for (int from = 0; from < byModel.size(); from += BATCH_SIZE) {
            List<SkillClassifier.Candidate> batch = byModel.subList(from, Math.min(from + BATCH_SIZE, byModel.size()))
                    .stream()
                    .map(kp -> new SkillClassifier.Candidate(kp.id(), kp.type(), kp.title(), kp.summary()))
                    .toList();
            assigned.putAll(classifier.classify(batch));
        }
        long seconds = (System.currentTimeMillis() - started) / 1000;

        Map<String, String> names = skillService.graph().skills().stream()
                .collect(Collectors.toMap(Skill::slug, Skill::name));
        Function<String, String> nameOf = slug -> slug == null ? "（漏了）"
                : "other".equals(slug) ? "其他" : names.getOrDefault(slug, slug);
        List<Classified> results = all.stream()
                .map(kp -> {
                    String skill = kp.type() == KnowledgePointType.EXPERIENCE ? SkillService.PROJECT : assigned.get(kp.id());
                    String name = SkillService.PROJECT.equals(skill) ? "项目经历" : nameOf.apply(skill);
                    return new Classified(kp.id(), kp.type().label(), kp.title(), skill, name);
                })
                .toList();

        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path dir = data.resolve("experiments/skill-classification-" + stamp + "-" + model.replaceAll("[^\\w.-]", "_"));
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("result.json"), json.writeValueAsString(results), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("sample.md"), report(results, byModel.size(), seconds), StandardCharsets.UTF_8);
        System.out.println("结果写在 " + dir.toAbsolutePath());
    }

    private String report(List<Classified> results, int byModel, long seconds) {
        StringBuilder out = new StringBuilder();
        out.append("# 技能分类的小实验\n\n");
        out.append("- 模型：").append(model).append("，prompt ").append(SkillClassifier.PROMPT_VERSION).append('\n');
        out.append("- 知识点 ").append(results.size()).append(" 个，其中 ").append(results.size() - byModel)
                .append(" 个个人经历按规则归项目经历，").append(byModel).append(" 个交给模型，用时 ").append(seconds).append(" 秒\n");
        long missing = results.stream().filter(r -> r.skill() == null).count();
        out.append("- 模型漏掉的：").append(missing).append(" 个\n\n");

        out.append("## 各技能的数量\n\n| 技能 | 数量 |\n| --- | --- |\n");
        Map<String, Long> counts = results.stream()
                .collect(Collectors.groupingBy(Classified::skillName, TreeMap::new, Collectors.counting()));
        counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .forEach(e -> out.append("| ").append(e.getKey()).append(" | ").append(e.getValue()).append(" |\n"));

        List<Classified> candidates = new ArrayList<>(results.stream()
                .filter(r -> !SkillService.PROJECT.equals(r.skill()))
                .toList());
        Collections.shuffle(candidates, new Random(Long.getLong("skill.seed", 140)));
        out.append("\n## 随机抽的 ").append(SAMPLE_SIZE).append(" 个\n\n");
        out.append("“对吗”一栏：对的留空，不对的写应该分到哪个技能。\n\n");
        out.append("| # | 标题 | 类型 | 分到 | 对吗 |\n| --- | --- | --- | --- | --- |\n");
        List<Classified> sample = candidates.subList(0, Math.min(SAMPLE_SIZE, candidates.size()));
        for (int i = 0; i < sample.size(); i++) {
            Classified r = sample.get(i);
            out.append("| ").append(i + 1).append(" | ").append(r.title().replace("|", "\\|")).append(" | ")
                    .append(r.type()).append(" | ").append(r.skillName()).append(" |  |\n");
        }

        out.append("\n## 分到“其他”的全部\n\n");
        results.stream().filter(r -> "other".equals(r.skill()))
                .forEach(r -> out.append("- ").append(r.title()).append('\n'));
        return out.toString();
    }
}
