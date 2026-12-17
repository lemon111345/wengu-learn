package com.wengu.skill.dto;

/** 官方题的审核状态（决策 049 第 7 节）。草稿默认也可见，页面上写明还没有人工审核（决策 061 第 8 节） */
public enum TemplateStatus {

    /** 写好了，还没有人工审核 */
    DRAFT,

    /** 作者核对过 */
    REVIEWED,

    /** 有经验的工程师审过 */
    EXPERT_REVIEWED
}
