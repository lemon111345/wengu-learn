package com.wengu.skill.dto;

/**
 * 官方题要点的出处（决策 049 第 7 节）：优先官方文档和经典书籍。
 *
 * @param url 书没有网址时为 null
 */
public record TemplateSource(String name, String url) {
}
