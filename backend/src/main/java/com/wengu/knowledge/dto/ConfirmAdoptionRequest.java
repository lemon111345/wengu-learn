package com.wengu.knowledge.dto;

import com.wengu.knowledge.entity.AdoptionDecision;

import java.util.Map;

/**
 * 确认加入官方题。
 *
 * @param decisions 用户改过的：官方题 slug → 怎么处理。没写的按默认：判断成同一道的关联，其余的加入；为 null 时全部按默认
 */
public record ConfirmAdoptionRequest(Map<String, AdoptionDecision> decisions) {
}
