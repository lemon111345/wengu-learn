package com.wengu.knowledge.dto;

import com.wengu.knowledge.entity.KnowledgePointStatus;
import com.wengu.knowledge.entity.SkillSource;
import com.wengu.knowledge.entity.TopicSource;

import java.util.List;

/**
 * 知识库右侧的知识点详情（ui.md 5.9，#50）。
 *
 * @param status        暂停按钮显示“暂停复习”还是“恢复复习”看它：只收录的类型也可能被暂停，mastery 表达不了
 * @param nextReview    下次复习，规则同列表
 * @param aiSummary     AI 写的要点原文（确认时关联的草稿条目），“恢复 AI 版本”用；不是从草稿来的为 null
 * @param summaryEdited 要点和 AI 原文不同（忽略首尾空白）；没有 AI 原文时为 false
 * @param reviews       学习记录，最近的在前，包括并进来的知识点的
 * @param sources       来源材料，按导入顺序
 * @param skill         主技能：官方技能的 slug、project、other 或 unclassified（#140，决策 057）
 * @param skillSource   谁分的；还没分时为 null
 * @param topic         主技能下的主题：主题 slug、none（没分主题）或 unclassified（还没分）；
 *                      主技能不是官方技能（项目经历、其他、还没分）时为 null，没有主题（#157，决策 058）
 * @param topicSource   谁分的主题；还没分或没有主题时为 null
 */
public record KnowledgePointDetail(long id, String title, KnowledgePointType type, KnowledgePointStatus status,
                                   Mastery mastery, NextReview nextReview, String summary, String aiSummary,
                                   boolean summaryEdited, List<StudyRecord> reviews, List<SourceRef> sources,
                                   String skill, SkillSource skillSource, String topic, TopicSource topicSource) {
}
