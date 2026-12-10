package com.wengu.knowledge.dto;

/**
 * 模型给一个知识点选的技能（决策 057）。
 *
 * @param id    知识点在这次请求里的编号，从 1 开始，不是数据库 id：编号短，模型不容易抄错
 * @param skill 官方技能的 slug，或 other
 */
public record SkillAssignment(int id, String skill) {
}
