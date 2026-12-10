package com.wengu.skill.dto;

import java.util.List;

/**
 * 图谱里的一个技能。名字、说明、主题来自技能文件，领域和档位来自图谱文件。
 *
 * @param slug        如 spring，发布后不改；知识点的 skill_slug 记的就是它
 * @param domain      所属领域，只用来分组显示
 * @param description 范围和边界，一句话，给分类的模型看
 * @param topics      按推荐的学习顺序，第一个是“总览”
 */
public record Skill(String slug, String name, String domain, Tier tier, String description, List<Topic> topics) {
}
