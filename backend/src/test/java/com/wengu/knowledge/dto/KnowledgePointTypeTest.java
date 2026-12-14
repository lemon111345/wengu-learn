package com.wengu.knowledge.dto;

import com.wengu.skill.service.SkillService;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgePointTypeTest {

    /**
     * skill 不依赖 knowledge，官方题的类型在 skill 里抄了一份名称（决策 061），这里核对：
     * 正好是参与调度的那些类型，加入官方题时能直接转成知识点类型
     */
    @Test
    void 官方题能用的类型正好是参与调度的类型() {
        assertThat(SkillService.TEMPLATE_TYPES).containsExactlyInAnyOrderElementsOf(
                Arrays.stream(KnowledgePointType.values()).filter(KnowledgePointType::isScheduled).map(Enum::name)
                        .toList());
    }
}
