package com.wengu.knowledge.dto;

/**
 * 编辑知识点，只改传了的字段，为 null 的不变（PATCH）。
 * “恢复 AI 版本”也走这里：前端把 AI 的原文填回要点再保存，同样留下一条修改记录（决策 029）。
 *
 * @param title   写成一个问题，去掉首尾空白后不能为空，最长 500 字
 * @param type    类型；改成或改离只收录的类型时，调度状态的处理见 KnowledgePointService.update
 * @param summary 要点，去掉首尾空白后不能为空
 * @param skill   主技能：官方技能的 slug、project 或 other（#140，决策 057）。和现在不同时才算改，改后来源记为用户
 * @param topic   主题：改后的主技能下的主题 slug，或 none（没分主题）（#157，决策 058）。和现在不同时才算改，改后来源记为用户。
 *                改了技能、没传主题的，主题清空，后台在新技能里重新选
 */
public record UpdateKnowledgePointRequest(String title, KnowledgePointType type, String summary, String skill,
                                          String topic) {

    /** 不改技能和主题 */
    public UpdateKnowledgePointRequest(String title, KnowledgePointType type, String summary) {
        this(title, type, summary, null, null);
    }

    /** 不改主题 */
    public UpdateKnowledgePointRequest(String title, KnowledgePointType type, String summary, String skill) {
        this(title, type, summary, skill, null);
    }
}
