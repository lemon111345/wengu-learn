package com.wengu.knowledge.dto;

import java.util.List;

/** 一次技能分类的结果，也是要求模型返回的 JSON 结构的根对象（决策 057）。 */
public record SkillClassificationResult(List<SkillAssignment> assignments) {
}
