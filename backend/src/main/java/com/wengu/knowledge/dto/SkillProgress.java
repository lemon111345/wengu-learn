package com.wengu.knowledge.dto;

import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;

/**
 * 一组知识点各状态的数量，技能条和后面的文字用它（#141）。不给百分比，也不合成一个分数（决策 049 第 3 节）。
 *
 * @param total  参与调度的数量，等于除“只收录”外各状态之和
 * @param counts 各状态的数量，六种都有，没有的为 0；“只收录”也在里面，但不算进 total
 */
public record SkillProgress(int total, Map<SkillStatus, Integer> counts) {

    public static SkillProgress of(Collection<SkillStatus> statuses) {
        Map<SkillStatus, Integer> counts = new EnumMap<>(SkillStatus.class);
        for (SkillStatus status : SkillStatus.values()) {
            counts.put(status, 0);
        }
        statuses.forEach(status -> counts.merge(status, 1, Integer::sum));
        return new SkillProgress(statuses.size() - counts.get(SkillStatus.RECORD_ONLY), counts);
    }
}
