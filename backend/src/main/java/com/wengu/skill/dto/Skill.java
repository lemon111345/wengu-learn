package com.wengu.skill.dto;

import java.util.List;

/**
 * 图谱里的一个技能。名字、说明、主题来自技能文件，领域、档位和在技能图上的位置来自图谱文件。
 *
 * @param slug        如 spring，发布后不改；知识点的 skill_slug 记的就是它
 * @param domain      所属领域，只用来分组显示
 * @param description 范围和边界，一句话，给分类的模型看
 * @param topics      按推荐的学习顺序，第一个是“总览”
 * @param parent      技能图主干上的上级（决策 060），最上面一行的为 null。只决定画在哪儿，不限制先学哪个
 * @param column      画在第几列，从 0 开始；上级在下级的正中，所以可能是 0.5 这样的
 * @param row         画在第几行，从 0 开始，等于上面有几级
 */
public record Skill(String slug, String name, String domain, Tier tier, String description, List<Topic> topics,
                    String parent, double column, int row) {
}
