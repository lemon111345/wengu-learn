package com.wengu.knowledge.dto;

/**
 * 模型给一个知识点选的主题（#157，决策 058）。
 *
 * @param id    知识点在这次请求里的编号，从 1 开始，不是数据库 id
 * @param topic 这个技能下的主题 slug，或 none（选不出）
 */
public record TopicAssignment(int id, String topic) {
}
