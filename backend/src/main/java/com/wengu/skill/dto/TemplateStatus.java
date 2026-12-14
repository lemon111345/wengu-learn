package com.wengu.skill.dto;

/** 官方题的审核状态（决策 049 第 7 节）。草稿只在打开 wengu.content.show-drafts 时可见，作者本地写内容时用 */
public enum TemplateStatus {

    DRAFT,

    /** 作者审过，对所有人可见 */
    REVIEWED,

    /** 专家也审过 */
    EXPERT_REVIEWED
}
