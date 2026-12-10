package com.wengu.knowledge.entity;

/**
 * 知识点的主技能是谁分的，按名称存进 knowledge_point.skill_source（V21，决策 049 第 5 节）。
 * 为空表示还没分。区分 AI 和 USER，是为了重新分类时不覆盖用户改过的。
 */
public enum SkillSource {
    /** 模型分的 */
    AI,
    /** 用户在知识库里改的 */
    USER,
    /** 按规则归到项目经历的：个人经历类，包括源码抽出的（不调用模型） */
    RULE,
    /** 来自官方题（第 4 步，#144） */
    TEMPLATE
}
