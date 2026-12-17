package com.wengu.knowledge.dto;

/** 官方题改了要点之后，用户已经加入的那道怎么处理（决策 064） */
public enum UpdateDecision {

    /** 换成官方现在的标题、类型和要点 */
    REPLACE,

    /** 保持自己的，官方再改之前不再提示 */
    KEEP
}
