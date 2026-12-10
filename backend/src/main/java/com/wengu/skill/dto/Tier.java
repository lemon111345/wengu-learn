package com.wengu.skill.dto;

/**
 * 技能在图谱里的档位（决策 049 第 1 节）。标在图谱和技能的关系上：同一个技能在不同图谱里档位可以不同。
 */
public enum Tier {

    /** 必会：面试一定会问 */
    REQUIRED("必会"),
    /** 常考 */
    COMMON("常考"),
    /** 加分：看得到，不压人 */
    BONUS("加分");

    private final String label;

    Tier(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
