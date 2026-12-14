package com.wengu.knowledge.dto;

import java.util.List;

/**
 * 模型对一道官方题的对照结果（#144，决策 061）。模型只对照，算不算同一道由 TemplateMatcher 按覆盖的比例决定。
 *
 * @param template 官方题的编号，输入里 T 后面的数字
 * @param existing 问同一件事、最接近的知识点编号，输入里 E 后面的数字；没有时为 null
 * @param covered  这个知识点点到了官方题的第几条要点，从 1 开始
 */
public record TemplateMatch(int template, Integer existing, List<Integer> covered) {
}
