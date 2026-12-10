package com.wengu.skill.dto;

/**
 * 技能下的一个主题（决策 056）。每个技能的第一个主题是“总览”。
 *
 * @param slug        技能 slug 加一段，如 spring.ioc，发布后不改
 * @param description 范围，一句话，给分类的模型看，技能页上也显示
 */
public record Topic(String slug, String name, String description) {
}
