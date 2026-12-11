package com.wengu.skill.dto;

import java.util.List;

/**
 * 一张图谱（决策 049 第 1 节）。这一版只有“Java 后端（校招 / 实习）”。
 *
 * @param skills 按图谱文件里的顺序：先按领域，领域内按文件里的先后
 * @param links  不同技能的主题之间相通的地方（决策 060），按文件里的顺序
 */
public record SkillGraph(String slug, String name, List<Skill> skills, List<TopicLink> links) {
}
