package com.wengu.skill.dto;

/**
 * 官方题的深度：在面试的追问链上处在哪一层（决策 056 第 3 节）。同时决定算不算核心题（决策 061 第 1 节）：
 * 主问、追问是核心，计入技能条的分母；深挖是拓展，想深入时再加入。
 */
public enum Depth {

    /** 这个主题几乎一定会问的主线题 */
    MAIN,

    /** 接着主问往下一层，常问 */
    FOLLOW_UP,

    /** 源码级或少见的细节，简历写了相关内容时再学 */
    DEEP;

    /** 算不算核心题 */
    public boolean core() {
        return this != DEEP;
    }
}
