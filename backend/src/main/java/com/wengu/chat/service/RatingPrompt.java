package com.wengu.chat.service;

import com.wengu.chat.entity.Message;
import com.wengu.knowledge.dto.StudyMaterial;

import java.util.List;

/** AI 评分建议的 prompt 和输入（决策 008、026）。输入格式和 #14 实验一致，离线重评的结论才能沿用。 */
final class RatingPrompt {

    /** v5（#148）：第一次学习时讲完能完整答出就是良好，简单留给讲解前就会的；复习另有简单的标准 */
    static final String VERSION = "v5";

    /** 评分要稳定：同一段对话多评几次结果应该一样，和 #14 实验一致 */
    static final double TEMPERATURE = 0.2;

    private static final String PROMPT_PATH = "prompts/rating-suggestion-" + VERSION + ".md";

    private RatingPrompt() {
    }

    static String system() {
        return LearningChatPrompt.load(PROMPT_PATH);
    }

    /**
     * 知识点、要点和整段学习对话。要点是评分标准；对话不含第一条知识点信息。
     * review 为 true 表示这次是复习：v5 对第一次学习和复习的“简单”标准不同。格式和 #148 实验（DbRerateExperiment）一致
     */
    static String input(StudyMaterial material, boolean review, List<Message> messages) {
        return """
                知识点：%s
                类型：%s（%s）
                这次是：%s
                要点：%s

                对话记录：

                %s""".formatted(material.title(), material.type().name(), material.type().label(),
                review ? "复习" : "第一次学习", material.summary(), LearningChatPrompt.transcript(messages));
    }
}
