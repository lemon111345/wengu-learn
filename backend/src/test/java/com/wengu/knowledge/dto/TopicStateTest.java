package com.wengu.knowledge.dto;

import org.junit.jupiter.api.Test;

import java.util.List;

import static com.wengu.knowledge.dto.SkillStatus.DIMMED;
import static com.wengu.knowledge.dto.SkillStatus.KNOWN;
import static com.wengu.knowledge.dto.SkillStatus.LEARNED;
import static com.wengu.knowledge.dto.SkillStatus.NEW;
import static com.wengu.knowledge.dto.SkillStatus.RECORD_ONLY;
import static com.wengu.knowledge.dto.SkillStatus.SOLID;
import static org.assertj.core.api.Assertions.assertThat;

/** 技能图上主题的状态（#141，决策 060） */
class TopicStateTest {

    private static TopicState of(SkillStatus... statuses) {
        return TopicState.of(SkillProgress.of(List.of(statuses)));
    }

    @Test
    void 没有题_或只有只收录的_算还没有题() {
        assertThat(of()).isEqualTo(TopicState.EMPTY);
        assertThat(of(RECORD_ONLY)).isEqualTo(TopicState.EMPTY);
    }

    @Test
    void 全没学_学了一部分_都学过() {
        assertThat(of(NEW, NEW)).isEqualTo(TopicState.NEW);
        assertThat(of(LEARNED, NEW)).isEqualTo(TopicState.PARTIAL);
        assertThat(of(LEARNED, SOLID)).isEqualTo(TopicState.LIT);
        // 只收录的题不能学，不挡着点亮
        assertThat(of(LEARNED, RECORD_ONLY)).isEqualTo(TopicState.LIT);
    }

    @Test
    void 都学过但有变暗的_算变暗_没学完时还是学了一部分() {
        assertThat(of(SOLID, DIMMED)).isEqualTo(TopicState.DIMMED);
        assertThat(of(DIMMED, NEW)).isEqualTo(TopicState.PARTIAL);
    }

    @Test
    void 每道都牢固才算牢固_已会算学过但不算牢固() {
        assertThat(of(SOLID, SOLID)).isEqualTo(TopicState.SOLID);
        assertThat(of(SOLID, KNOWN)).isEqualTo(TopicState.LIT);
        assertThat(of(KNOWN)).isEqualTo(TopicState.LIT);
    }

    @Test
    void 点亮包括牢固_不包括变暗() {
        assertThat(TopicState.values()).filteredOn(TopicState::lit)
                .containsExactly(TopicState.LIT, TopicState.SOLID);
    }
}
