package com.wengu.knowledge.dto;

import com.wengu.skill.dto.Tier;

import java.util.List;

/**
 * 技能页（#141，ui.md 5.14）。分组和顺序都由后端定好，客户端只负责显示。
 *
 * @param graphName  图谱名
 * @param progress   你的知识点：全部知识点的各状态数量，包括还没分技能的和不考虑的技能里的
 * @param skillCount 参与调度的知识点分在几个官方技能里
 * @param checklist  必会清单；清单里一道官方题都没有时为 null
 * @param tiers      必会、常考、加分三组，组内按图谱里的顺序，不含不考虑的技能；没有知识点的技能也在
 * @param project    项目经历
 * @param other      其他：没对上官方技能的
 * @param ignored    不考虑的技能，按图谱里的顺序
 */
public record SkillOverview(String graphName, SkillProgress progress, int skillCount, Checklist checklist,
                            List<TierGroup> tiers, SkillRow project, SkillRow other, List<SkillRow> ignored) {

    /**
     * 必会清单：必会技能的官方核心题合起来（决策 049 第 2 节），不含不考虑的技能。
     * 官方题是一个技能一个技能写的，没写全时要让用户看得出来，所以另给两个技能数。
     *
     * @param skillCount   清单包括几个技能
     * @param coveredCount 其中几个已经有官方题
     */
    public record Checklist(CoreProgress core, int skillCount, int coveredCount) {
    }

    /** 一个档位和它的技能 */
    public record TierGroup(Tier tier, List<SkillRow> skills) {
    }

    /**
     * 列表里的一行。
     *
     * @param slug     技能 slug、project 或 other，拿它取详情
     * @param domain   领域；项目经历、其他没有，为 null
     * @param progress 你的题
     * @param core     官方核心题；这个技能还没有时为 null，项目经历、其他始终为 null
     */
    public record SkillRow(String slug, String name, String domain, SkillProgress progress, CoreProgress core) {
    }
}
