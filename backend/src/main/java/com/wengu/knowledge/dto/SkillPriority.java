package com.wengu.knowledge.dto;

import com.wengu.skill.dto.Tier;

/**
 * 知识点按主技能排新学时的先后（#147，决策 062），从先到后就是声明的顺序，不能随便调换。
 * <p>
 * 比 {@link Tier} 多两种：不在图谱里的和用户不考虑的。plan 不依赖 skill，只认识这个枚举（决策 049 第 10 节）。
 */
public enum SkillPriority {

    REQUIRED,
    COMMON,
    BONUS,
    /** 项目经历、没对上官方技能的、还没分技能的 */
    OTHER,
    /** 用户不考虑的技能，不管它在哪一档 */
    IGNORED;

    /** 不写 default：以后图谱加了档位，这里编译不过，逼着想清楚排在哪 */
    public static SkillPriority of(Tier tier) {
        return switch (tier) {
            case REQUIRED -> REQUIRED;
            case COMMON -> COMMON;
            case BONUS -> BONUS;
        };
    }
}
