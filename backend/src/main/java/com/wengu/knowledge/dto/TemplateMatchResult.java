package com.wengu.knowledge.dto;

import java.util.List;

/** 判断官方题和已有知识点是不是同一道时，模型的输出：每道官方题一项 */
public record TemplateMatchResult(List<TemplateMatch> matches) {
}
