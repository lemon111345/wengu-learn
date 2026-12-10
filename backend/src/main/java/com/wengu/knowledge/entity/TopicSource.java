package com.wengu.knowledge.entity;

/**
 * 知识点的主题是谁分的（#157，决策 056、058）。为空表示还没分。
 */
public enum TopicSource {
    /** 模型在主技能的主题里选的；选不出时主题为空，表示“没分主题” */
    AI,
    /** 用户在知识库里改的，重新分类不会覆盖 */
    USER,
    /** 来自关联的官方题（第 4 步，#144） */
    TEMPLATE
}
