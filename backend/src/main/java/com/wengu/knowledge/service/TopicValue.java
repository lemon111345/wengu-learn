package com.wengu.knowledge.service;

import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.service.SkillService;

import java.util.Optional;

/**
 * 知识点的主题在接口里怎么表示（#157，决策 058），和技能的 {@link SkillValue} 同一个思路：
 * <ul>
 *   <li>主技能下的主题 slug，如 spring.aop</li>
 *   <li>{@link #NONE}：分过了，但选不出主题（库里 topic_slug 为空、topic_source 有值），技能详情里的“没分主题”</li>
 *   <li>{@link SkillValue#UNCLASSIFIED}：还没分（库里两列都为空），不能改成它</li>
 *   <li>null：主技能不是官方技能（项目经历、其他、还没分技能），没有主题</li>
 * </ul>
 */
final class TopicValue {

    static final String NONE = "none";

    private TopicValue() {
    }

    /** 知识点的主技能对应的官方技能；项目经历、其他、还没分、已经不在图谱里的都没有 */
    static Optional<Skill> skillOf(KnowledgePoint kp, SkillService skills) {
        return kp.getSkillSource() == null ? Optional.empty() : skills.find(kp.getSkillSlug());
    }

    /**
     * 知识点的主题在接口里的值。库里的主题已经不在这个技能的主题列表里的（以后改了技能文件），按“没分主题”算。
     */
    static String of(KnowledgePoint kp, SkillService skills) {
        Optional<Skill> skill = skillOf(kp, skills);
        if (skill.isEmpty()) {
            return null;
        }
        if (kp.getTopicSource() == null) {
            return SkillValue.UNCLASSIFIED;
        }
        return belongsTo(kp.getTopicSlug(), skill.get()) ? kp.getTopicSlug() : NONE;
    }

    /** 能不能改成这个值：这个技能下的主题，或者没分主题 */
    static boolean isAssignable(String value, Skill skill) {
        return NONE.equals(value) || belongsTo(value, skill);
    }

    /** 接口里的值存进 topic_slug 时是什么：“没分主题”存空值 */
    static String toSlug(String value) {
        return NONE.equals(value) ? null : value;
    }

    static boolean belongsTo(String topic, Skill skill) {
        return topic != null && skill.topics().stream().anyMatch(t -> t.slug().equals(topic));
    }
}
