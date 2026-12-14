package com.wengu.knowledge.dto;

/**
 * 开始加入官方题。
 *
 * @param skill 官方技能的 slug，加入它的核心题；为 null 是整份必会清单
 */
public record StartAdoptionRequest(String skill) {
}
