package com.wengu.knowledge.dto;

import com.wengu.skill.dto.Depth;
import com.wengu.skill.dto.TemplateStatus;
import com.wengu.skill.dto.Tier;

import java.util.List;

/**
 * 技能详情（#141，ui.md 5.14）。项目经历、其他没有领域、档位、说明和主题，这几项为 null。
 *
 * @param slug     技能 slug、project 或 other
 * @param ignored  是不是标为不考虑了；项目经历、其他始终为 false
 * @param progress 你的题
 * @param core     官方核心题；这个技能还没有时为 null，项目经历、其他始终为 null
 * @param sections 按主题分节，顺序同技能文件，没有题的主题也在；有没分主题的题时，最后多一节 slug 为 none 的。
 *                 项目经历、其他不分主题，有题时只有一节，slug 为 null
 */
public record SkillDetail(String slug, String name, String domain, Tier tier, String description, boolean ignored,
                          SkillProgress progress, CoreProgress core, List<Section> sections) {

    /**
     * 一节。
     *
     * @param slug        主题 slug；none 是“没分主题”（分不出的和还没分的）；null 是不分主题
     * @param name        主题名；不分主题时为 null
     * @param description 主题的一句话说明；没分主题、不分主题时为 null
     * @param progress    你放在这一节的题，包括对应着官方题的；没加入的官方题不算
     * @param templates   官方题，包括深挖和没加入的，按文件里的顺序；没有时为空
     * @param items       你自己的题：放在这一节、没有显示在 templates 里的。
     *                    按“是什么 → 原理与取舍 → 实战”排，同一层按学习顺序
     */
    public record Section(String slug, String name, String description, SkillProgress progress,
                          List<TemplateItem> templates, List<Item> items) {
    }

    /**
     * 一道官方题，始终在官方给它定的主题里。
     *
     * @param title     官方题的标题，你那道的可能不一样
     * @param kp        对应你的哪道题，状态看它；没加入时为 null
     * @param inSection 对应的那道题就放在这一节，算在这一节的 progress 里。没加入、被你改到别的主题或技能时为 false，
     *                  这时它列在你放的那一节的 items 里。技能图上每道题画一个点，靠它才不会漏掉或画两遍
     * @param status    有没有人审核过，页面据此写明（决策 061 第 8 节）
     */
    public record TemplateItem(String slug, String title, KnowledgePointType type, Depth depth, Item kp,
                               boolean inSection, TemplateStatus status) {
    }

    /** 一道题 */
    public record Item(long id, String title, KnowledgePointType type, SkillStatus status) {
    }
}
