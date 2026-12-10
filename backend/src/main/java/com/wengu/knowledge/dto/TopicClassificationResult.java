package com.wengu.knowledge.dto;

import java.util.List;

/**
 * 一次主题分类的结果，也是要求模型返回的 JSON 结构的根对象（#157，决策 058）：每个知识点一项。
 */
public record TopicClassificationResult(List<TopicAssignment> assignments) {
}
