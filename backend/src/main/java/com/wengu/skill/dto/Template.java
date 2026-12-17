package com.wengu.skill.dto;

import java.util.List;

/**
 * 一道官方题（决策 049 第 7 节、决策 061）。写在技能文件的 templates 里，文件里的顺序就是推荐的学习顺序。
 *
 * @param skill   属于哪个技能，读文件时填上，文件里不写
 * @param slug    技能 slug 加一段，如 redis.rdb-vs-aof，发布后不改；用户的知识点记的就是它
 * @param version 要点改了就加 1，从 1 开始
 * @param topic   属于技能下的哪个主题，写主题的 slug
 * @param type    知识点类型的名称，如 MECHANISM。skill 不依赖 knowledge，所以用字符串，能用的见
 *                {@code SkillService.TEMPLATE_TYPES}
 * @param title   写成一个问题
 * @param summary 要点
 * @param sources 至少一个
 * @param changes 从第 2 版起每版一句话，说明改了什么；第 1 版为空。已经加入的人靠它决定要不要换成新的（决策 064）
 */
public record Template(String skill, String slug, int version, TemplateStatus status, Depth depth, String topic,
                       String type, String title, String summary, List<TemplateSource> sources, List<String> changes) {
}
