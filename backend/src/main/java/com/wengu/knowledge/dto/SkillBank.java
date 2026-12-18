package com.wengu.knowledge.dto;

import com.wengu.skill.dto.Tier;

import java.util.List;

/**
 * 题库页（#198，决策 065）：官方题按技能列出来，每个技能能看到几道、前几道是什么、加入了多少。
 * 分组和顺序由后端定好，客户端只负责显示。全部题目在技能详情（{@link SkillDetail}）里看。
 *
 * @param graphName     图谱名
 * @param templateCount 看得到的官方题一共几道，含深挖
 * @param checklist     必会清单，和技能页的一样；一道官方题都没有时为 null
 * @param tiers         必会、常考、加分三组，组内按图谱里的顺序；不考虑的技能也在，带着标记
 */
public record SkillBank(String graphName, int templateCount, SkillOverview.Checklist checklist,
                        List<TierGroup> tiers) {

    /** 一个档位和它的技能 */
    public record TierGroup(Tier tier, List<BankSkill> skills) {
    }

    /**
     * 题库里的一个技能。
     *
     * @param domain    领域
     * @param ignored   用户标了不考虑；不考虑的技能不在必会清单里，但它的题照样能加入
     * @param core      核心题（主问、追问）加入和学到哪了；这个技能还没有官方题时为 null
     * @param deepCount 深挖题几道，只在详情里列出，还不能加入
     * @param preview   前几道主问的标题，按推荐的学习顺序；没有官方题时为空
     */
    public record BankSkill(String slug, String name, String domain, boolean ignored, CoreProgress core,
                            int deepCount, List<String> preview) {
    }
}
