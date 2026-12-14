package com.wengu.knowledge.dto;

import com.wengu.knowledge.entity.AdoptionDecision;
import com.wengu.skill.dto.Template;

import java.util.List;

/**
 * 加入官方题时的一项。
 *
 * @param template 官方题，带要点和出处，用户要对照着看
 * @param existing 用户的题里和它最接近的一道，可以关联到它；没有接近的为 null
 * @param missing  官方题的要点里，最接近的那道没点到的几条原文；没有接近的时为空
 * @param decision 用户确认后怎么处理的；还没确认时为 null
 */
public record AdoptionItem(Template template, Existing existing, List<String> missing, AdoptionDecision decision) {

    /** 用户已有的知识点 */
    public record Existing(long id, String title, String summary) {
    }
}
