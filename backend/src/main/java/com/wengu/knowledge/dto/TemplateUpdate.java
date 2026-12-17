package com.wengu.knowledge.dto;

import com.wengu.skill.dto.Template;

import java.util.List;

/**
 * 用户加入过、之后官方又改了的一道官方题（#189，决策 064）。
 *
 * @param kpId      对应用户的哪道题，后面的 title、type、summary 都是它现在的内容
 * @param template  官方题现在的内容
 * @param changes   用户加入（或者上次处理）之后的每一版改了什么，从旧到新
 * @param suggested 默认怎么处理：原样复制来、没有改过的换成官方的，其余的保持自己的
 */
public record TemplateUpdate(long kpId, String title, KnowledgePointType type, String summary, Template template,
                             List<String> changes, UpdateDecision suggested) {
}
