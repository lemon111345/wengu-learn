package com.wengu.knowledge.dto;

import com.wengu.skill.dto.Tier;

import java.util.List;

/**
 * 技能详情（#141，ui.md 5.14）。项目经历、其他没有领域、档位、说明和主题，这几项为 null。
 *
 * @param slug     技能 slug、project 或 other
 * @param ignored  是不是标为不考虑了；项目经历、其他始终为 false
 * @param sections 按主题分节，顺序同技能文件，没有题的主题也在；有没分主题的题时，最后多一节 slug 为 none 的。
 *                 项目经历、其他不分主题，有题时只有一节，slug 为 null
 */
public record SkillDetail(String slug, String name, String domain, Tier tier, String description, boolean ignored,
                          SkillProgress progress, List<Section> sections) {

    /**
     * 一节。
     *
     * @param slug        主题 slug；none 是“没分主题”（分不出的和还没分的）；null 是不分主题
     * @param name        主题名；不分主题时为 null
     * @param description 主题的一句话说明；没分主题、不分主题时为 null
     * @param items       按“是什么 → 原理与取舍 → 实战”排，同一层按学习顺序
     */
    public record Section(String slug, String name, String description, SkillProgress progress, List<Item> items) {
    }

    /** 一道题 */
    public record Item(long id, String title, KnowledgePointType type, SkillStatus status) {
    }
}
