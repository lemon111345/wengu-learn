package com.wengu.knowledge.dto;

/**
 * 给知识点分技能和主题的进度（#140、#157，决策 057、058）。前端发现有还没分的就请求开始分，分的过程中每 3 秒取一次。
 * 同一个任务先分技能、再分主题。
 *
 * @param unclassified      还没分技能的知识点数，删除的不算
 * @param running           后台正在分
 * @param error             上一次没分完的原因，给用户看的一句话；没有出错时为 null。重启后丢失，不影响下次再分
 * @param topicUnclassified 主技能是官方技能、还没分主题的知识点数（#157）。项目经历、其他、还没分技能的不算
 */
public record SkillClassificationStatus(int unclassified, boolean running, String error, int topicUnclassified) {
}
