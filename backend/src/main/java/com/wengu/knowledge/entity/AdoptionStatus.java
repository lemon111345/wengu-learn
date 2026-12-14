package com.wengu.knowledge.entity;

/** 一次加入官方题的状态（#144，决策 061），按名称存进 template_adoption.status。 */
public enum AdoptionStatus {
    /** AI 正在判断哪些已经有了，包括还在排队的 */
    RUNNING,
    /** 判断完了，等用户确认 */
    READY,
    /** 模型调用出错、输出不合格，或被重启中断。重新发起一次即可 */
    FAILED,
    /** 用户已确认，写进了知识点 */
    CONFIRMED
}
