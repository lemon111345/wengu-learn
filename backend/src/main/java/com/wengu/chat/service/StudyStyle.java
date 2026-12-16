package com.wengu.chat.service;

import com.wengu.chat.entity.Message;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.StudyMaterial;
import com.wengu.llm.dto.ChatTurn;

import java.util.List;

/**
 * 学习对话的三种学法（决策 063）：各自的学习 prompt、评分 prompt、版本号和回答上限。
 * 会话、对话、评分建议三处都从这里取，新增学法时不用到处找“是不是源码题”的判断。
 * <p>
 * 第一条消息和评分输入的格式，普通题和设计题相同；源码题要带上源码和细节，单独一套。
 */
enum StudyStyle {

    /** 普通知识点：面试版流程，目标 3 次回答（#149） */
    NORMAL(LearningChatPrompt.VERSION, LearningChatPrompt.system(), RatingPrompt.VERSION, RatingPrompt.system(),
            LearningChatPrompt.MAX_ANSWERS, LearningChatPrompt.MAX_ANSWERS),

    /** 带源码的个人经历题：按要点逐点走（#90） */
    CODE(CodeChatPrompt.VERSION, CodeChatPrompt.system(), CodeChatPrompt.RATING_VERSION, CodeChatPrompt.ratingSystem(),
            CodeChatPrompt.MAX_ANSWERS, CodeChatPrompt.MAX_ANSWERS) {
        @Override
        List<ChatTurn> history(StudyMaterial material, LearningChatPrompt.Review review, List<Message> messages) {
            return CodeChatPrompt.history(material, review, messages);
        }

        @Override
        String ratingInput(StudyMaterial material, boolean review, List<Message> messages) {
            return CodeChatPrompt.ratingInput(material, review, messages);
        }
    },

    /**
     * 系统设计题（#179）：没有唯一答案，追问取舍和出问题时的情况，评分看方案能不能跑通。
     * 第一次学目标 4 次回答，留一次余量。复习目标 2～3 次，上限就是 3 次：第 2 次回答后附上“只剩最后一轮”的提示，
     * 老师自己要求完整作答时常漏掉【完整作答】标记，附了提示就不会（docs/experiments/179）
     */
    DESIGN("design-v1", LearningChatPrompt.load("prompts/design-learning-chat-v1.md"),
            "design-v1", LearningChatPrompt.load("prompts/design-rating-suggestion-v1.md"), 5, 3);

    private final String version;
    private final String system;
    private final String ratingVersion;
    private final String ratingSystem;
    private final int maxAnswers;
    private final int maxReviewAnswers;

    StudyStyle(String version, String system, String ratingVersion, String ratingSystem,
               int maxAnswers, int maxReviewAnswers) {
        this.version = version;
        this.system = system;
        this.ratingVersion = ratingVersion;
        this.ratingSystem = ratingSystem;
        this.maxAnswers = maxAnswers;
        this.maxReviewAnswers = maxReviewAnswers;
    }

    /** 带源码的一律按源码题学，其余的看类型 */
    static StudyStyle of(StudyMaterial material) {
        if (material.code() != null) {
            return CODE;
        }
        return material.type() == KnowledgePointType.SYSTEM_DESIGN ? DESIGN : NORMAL;
    }

    /** 存进 study_session.prompt_version，以后分析效果时能区分 */
    String version() {
        return version;
    }

    /** 学习对话的 system prompt */
    String system() {
        return system;
    }

    /** 存进 rating_suggestion.prompt_version */
    String ratingVersion() {
        return ratingVersion;
    }

    /** 评分建议的 system prompt */
    String ratingSystem() {
        return ratingSystem;
    }

    /** 学生回答的上限：倒数第二次回答后提示老师要求完整作答，最后一次后要求收尾 */
    int maxAnswers(boolean review) {
        return review ? maxReviewAnswers : maxAnswers;
    }

    /** 发给模型的完整历史；review 为复习时以前的学习情况，第一次学习为 null */
    List<ChatTurn> history(StudyMaterial material, LearningChatPrompt.Review review, List<Message> messages) {
        return LearningChatPrompt.history(material, review, messages);
    }

    /** 评分建议的输入；review 表示这次是不是复习 */
    String ratingInput(StudyMaterial material, boolean review, List<Message> messages) {
        return RatingPrompt.input(material, review, messages);
    }
}
