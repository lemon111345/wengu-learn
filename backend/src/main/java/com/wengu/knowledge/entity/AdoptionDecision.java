package com.wengu.knowledge.entity;

/** 用户确认时，一道官方题最后怎么处理的（#144，决策 061）。记在 template_adoption.items 里。 */
public enum AdoptionDecision {
    /** 关联到已有的知识点 */
    LINKED,
    /** 复制成新的知识点 */
    ADDED,
    /** 用户取消勾选，这次不加入 */
    SKIPPED
}
