package com.wengu.knowledge.dto;

/**
 * 给知识点分技能的进度（#140，决策 057）。前端发现有还没分的就请求开始分，分的过程中每 3 秒取一次。
 *
 * @param unclassified 还没分技能的知识点数，删除的不算
 * @param running      后台正在分
 * @param error        上一次没分完的原因，给用户看的一句话；没有出错时为 null。重启后丢失，不影响下次再分
 */
public record SkillClassificationStatus(int unclassified, boolean running, String error) {
}
