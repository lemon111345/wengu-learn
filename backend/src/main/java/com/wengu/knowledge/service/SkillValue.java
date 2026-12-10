package com.wengu.knowledge.service;

import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.skill.service.SkillService;

/**
 * 知识点的技能在接口里怎么表示（决策 057）：一个字符串，知识库的筛选、详情和修改都用它。
 * <ul>
 *   <li>官方技能的 slug，如 spring</li>
 *   <li>{@link SkillService#PROJECT}：项目经历</li>
 *   <li>{@link #OTHER}：分过了，但没对上官方技能（库里 skill_slug 为空、skill_source 有值）</li>
 *   <li>{@link #UNCLASSIFIED}：还没分（库里两列都为空），只能用来筛选，不能改成它</li>
 * </ul>
 * 存储和接口分开：库里“其他”是空值（决策 049 第 5 节），接口里要能明确地说“改成其他”，PATCH 的 null 已经表示“不改”。
 */
final class SkillValue {

    static final String OTHER = "other";

    static final String UNCLASSIFIED = "unclassified";

    private SkillValue() {
    }

    /**
     * 知识点的技能在接口里的值。库里的 slug 已经不在官方列表里的（以后改了图谱），按“其他”显示，
     * 筛选“其他”时也能找到它们。
     */
    static String of(KnowledgePoint kp, SkillService skills) {
        if (kp.getSkillSource() == null) {
            return UNCLASSIFIED;
        }
        String slug = kp.getSkillSlug();
        if (SkillService.PROJECT.equals(slug) || skills.exists(slug)) {
            return slug;
        }
        return OTHER;
    }

    /** 能不能作为筛选条件：官方技能、项目经历、其他、还没分 */
    static boolean isFilter(String value, SkillService skills) {
        return UNCLASSIFIED.equals(value) || isAssignable(value, skills);
    }

    /** 能不能改成这个值：官方技能、项目经历、其他 */
    static boolean isAssignable(String value, SkillService skills) {
        return OTHER.equals(value) || SkillService.PROJECT.equals(value) || skills.exists(value);
    }

    /** 接口里的值存进 skill_slug 时是什么：“其他”存空值 */
    static String toSlug(String value) {
        return OTHER.equals(value) ? null : value;
    }
}
