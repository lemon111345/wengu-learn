package com.wengu.knowledge.dto;

import com.wengu.knowledge.entity.KnowledgePointStatus;
import com.wengu.review.dto.CardProgress;

/**
 * 技能页上一个知识点的状态（#141，决策 049 第 3 节、决策 055 第 5 节）。声明的顺序就是技能条从左到右的顺序。
 * <p>
 * 和知识库的 {@link Mastery} 回答的问题不同：那边只看记得多牢，这边还看多久没复习，
 * 所以知识库里“牢固”的题，这里可能已经“变暗”。
 */
public enum SkillStatus {

    /** 牢固：三周不复习也大概率答得出 */
    SOLID,
    /** 已会：用户标的，没经过复习验证，不算牢固 */
    KNOWN,
    /** 学过：现在答得出，还不牢 */
    LEARNED,
    /** 变暗：太久没复习，可能忘了 */
    DIMMED,
    /** 没学 */
    NEW,
    /** 只收录：不参与调度，不进技能条，也不算在总数里（决策 059） */
    RECORD_ONLY;

    /** 可提取率低于它算变暗。到期时是 0.9，所以变暗的一定已经到期 */
    static final double DIM_BELOW = 0.8;

    /**
     * 按先后顺序判断：只收录 → 已会 → 没学 → 变暗 → 牢固 → 学过。
     * 先判断已会：标了之后不再复习，可提取率一直往下掉，不先判断的话迟早都会“变暗”。
     * 暂停的照常判断：它们会因为不复习慢慢变暗，这是实情。
     *
     * @param scheduled 这个知识点是否参与调度，见 {@link KnowledgePointType#isScheduled(boolean)}
     * @param card      调度状态，没有时为 null
     */
    public static SkillStatus of(boolean scheduled, KnowledgePointStatus status, CardProgress card) {
        if (!scheduled) {
            return RECORD_ONLY;
        }
        if (status == KnowledgePointStatus.KNOWN) {
            return KNOWN;
        }
        if (card == null || card.lastReview() == null) {
            return NEW;
        }
        if (card.retrievability() < DIM_BELOW) {
            return DIMMED;
        }
        return card.stability() >= Mastery.SOLID_DAYS ? SOLID : LEARNED;
    }
}
