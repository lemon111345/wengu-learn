package com.wengu.knowledge.dto;

import java.util.Map;

/**
 * 技能图上一个主题的状态（决策 060），由它下面的题的 {@link SkillStatus} 得出。只收录的题不算。
 * <p>
 * “点亮”说的是你题库里这个主题的题都学过，不是说这个主题掌握了：导入新题后会退回“学了一部分”。
 */
public enum TopicState {

    /** 还没有题 */
    EMPTY,
    /** 一道都没学 */
    NEW,
    /** 学了一部分 */
    PARTIAL,
    /** 点亮：都学过（包括用户标了已会的），没有变暗的 */
    LIT,
    /** 牢固：每一道都牢固。已会的没经过复习验证，不算（决策 055） */
    SOLID,
    /** 变暗：都学过，但有题太久没复习，复习后恢复 */
    DIMMED;

    public static TopicState of(SkillProgress progress) {
        Map<SkillStatus, Integer> counts = progress.counts();
        int total = progress.total();
        int fresh = counts.get(SkillStatus.NEW);
        if (total == 0) {
            return EMPTY;
        }
        if (fresh == total) {
            return NEW;
        }
        if (fresh > 0) {
            return PARTIAL;
        }
        if (counts.get(SkillStatus.DIMMED) > 0) {
            return DIMMED;
        }
        return counts.get(SkillStatus.SOLID) == total ? SOLID : LIT;
    }

    /** 牢固也是点亮的 */
    public boolean lit() {
        return this == LIT || this == SOLID;
    }
}
