package com.wengu.skill.dto;

/**
 * 两个主题相通的地方（决策 060），如“数据结构 · 树”和“MySQL · 索引”。不分先后，from、to 只是文件里的顺序。
 *
 * @param from 主题 slug
 * @param to   主题 slug，和 from 不在同一个技能下
 * @param why  为什么相通，一句话，显示在技能图上
 */
public record TopicLink(String from, String to, String why) {
}
