package com.wengu.knowledge.entity;

/**
 * 知识点状态，按名称存进 knowledge_point.status。只有 ACTIVE 的参与每日计划；
 * 暂停和已会互斥，恢复都是改回 ACTIVE，复习进度不动。
 */
public enum KnowledgePointStatus {
    /** 正常参与每日计划 */
    ACTIVE,
    /** 暂停：暂时不学，知识点仍然存在（#25） */
    SUSPENDED,
    /** 已会：用户说自己会了，不再学、不再复习（#150，决策 055） */
    KNOWN
}
