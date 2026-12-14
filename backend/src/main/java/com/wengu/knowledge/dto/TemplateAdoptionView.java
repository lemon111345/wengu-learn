package com.wengu.knowledge.dto;

import com.wengu.knowledge.entity.AdoptionStatus;

import java.time.Instant;
import java.util.List;

/**
 * 一次加入官方题（#144，决策 061）。前端轮询它，直到 status 不是 RUNNING。
 *
 * @param skill   加入的是哪个技能；null 是整份必会清单
 * @param error   失败原因，直接显示给用户；没有失败时为 null
 * @param matched 已经有了的，默认关联到自己的那一道；判断完之前为空
 * @param added   还没有的，默认复制成新的知识点，也可能带着一道接近的；判断完之前为空
 */
public record TemplateAdoptionView(long id, String skill, AdoptionStatus status, String error,
                                   List<AdoptionItem> matched, List<AdoptionItem> added,
                                   Instant createdAt, Instant confirmedAt) {
}
