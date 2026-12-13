package com.wengu.knowledge.dto;

import java.util.List;

/**
 * 技能图（#141，决策 060，ui.md 5.14）。位置、点亮、快点亮的都由后端定好，客户端只负责画。
 *
 * @param graphName  图谱名
 * @param progress   全部知识点的各状态数量，和技能列表的汇总相同
 * @param litTopics  点亮的主题数，包括牢固的；不考虑的技能不算
 * @param topicCount 有题的主题数；不考虑的技能不算
 * @param nodes      图上的圆：全部官方技能按图谱里的顺序（不考虑的留在原位），最后是项目经历
 * @param other      其他：没对上官方技能的，图上没有它们的位置，只给数量
 * @param links      相通的地方，按图谱里的顺序
 * @param nearlyLit  快点亮的主题，差得最少的在前，最多几个；不考虑的技能不算
 */
public record SkillMap(String graphName, SkillProgress progress, int litTopics, int topicCount, List<Node> nodes,
                       SkillProgress other, List<Link> links, List<NearlyLit> nearlyLit) {

    /**
     * 图上的一个圆。
     *
     * @param slug      技能 slug 或 project，拿它取详情
     * @param parent    主干上的上级，没有时为 null
     * @param column    第几列，从 0 开始，上级在下级的正中，可能是 0.5 这样的
     * @param row       第几行，从 0 开始
     * @param lit       整个技能点亮：有题的主题全都点亮了
     * @param connected 和上级之间的线点亮：两头都至少点亮了一个主题；没有上级时为 false
     * @param topics    外圈，一段一个主题，顺序同技能文件，没有题的也在；项目经历不分主题，只有一段，slug、name 为 null
     */
    public record Node(String slug, String name, String parent, double column, int row, boolean ignored,
                       SkillProgress progress, boolean lit, boolean connected, List<TopicNode> topics) {
    }

    /** 外圈的一段 */
    public record TopicNode(String slug, String name, SkillProgress progress, TopicState state) {
    }

    /**
     * 两个主题相通的地方。
     *
     * @param connected 连通：两头都点亮了
     */
    public record Link(TopicRef from, TopicRef to, String why, boolean connected) {
    }

    /**
     * 快点亮的主题。
     *
     * @param remaining 还差几道没学
     */
    public record NearlyLit(TopicRef topic, int remaining) {
    }

    /** 某个技能下的某个主题 */
    public record TopicRef(String skillSlug, String skillName, String slug, String name) {
    }
}
