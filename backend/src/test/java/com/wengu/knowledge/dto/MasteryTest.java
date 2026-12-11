package com.wengu.knowledge.dto;

import com.wengu.knowledge.entity.KnowledgePointStatus;
import com.wengu.review.dto.CardProgress;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;

import static com.wengu.knowledge.entity.KnowledgePointStatus.ACTIVE;
import static com.wengu.knowledge.entity.KnowledgePointStatus.KNOWN;
import static com.wengu.knowledge.entity.KnowledgePointStatus.SUSPENDED;
import static org.assertj.core.api.Assertions.assertThat;

class MasteryTest {

    private static final Instant NOW = Instant.parse("2026-11-03T08:00:00Z");

    private static CardProgress reviewed(double stability) {
        return new CardProgress(1, stability, NOW, NOW, 0.9);
    }

    @ParameterizedTest
    @CsvSource({
            "100, SOLID",
            "21, SOLID",
            "20.99, FAMILIAR",
            "7, FAMILIAR",
            "6.99, FAIR",
            "2, FAIR",
            "1.99, SHAKY",
            "0.1, SHAKY"
    })
    void 学过的按稳定性分档_含下限不含上限(double stability, Mastery expected) {
        assertThat(Mastery.of(KnowledgePointType.CONCEPT.isScheduled(false), ACTIVE, reviewed(stability))).isEqualTo(expected);
    }

    @Test
    void 还没复习过或没有调度状态的是待学() {
        CardProgress newCard = new CardProgress(1, null, NOW, null, 0);
        assertThat(Mastery.of(KnowledgePointType.CONCEPT.isScheduled(false), ACTIVE, newCard)).isEqualTo(Mastery.NEW);
        assertThat(Mastery.of(KnowledgePointType.CONCEPT.isScheduled(false), ACTIVE, null)).isEqualTo(Mastery.NEW);
    }

    @Test
    void 暂停优先于待学和稳定性() {
        assertThat(Mastery.of(KnowledgePointType.CONCEPT.isScheduled(false), SUSPENDED, reviewed(30))).isEqualTo(Mastery.SUSPENDED);
        assertThat(Mastery.of(KnowledgePointType.CONCEPT.isScheduled(false), SUSPENDED, null)).isEqualTo(Mastery.SUSPENDED);
    }

    @Test
    void 已会优先于待学和稳定性_不算学过() {
        assertThat(Mastery.of(KnowledgePointType.CONCEPT.isScheduled(false), KNOWN, reviewed(30))).isEqualTo(Mastery.KNOWN);
        assertThat(Mastery.of(KnowledgePointType.CONCEPT.isScheduled(false), KNOWN, null)).isEqualTo(Mastery.KNOWN);
        // 没有“下次复习”：标了已会就不再复习
        assertThat(Mastery.KNOWN.isLearned()).isFalse();
        // 只收录的类型本来就不参与计划，标不标都显示只收录
        assertThat(Mastery.of(KnowledgePointType.SYSTEM_DESIGN.isScheduled(false), KNOWN, null)).isEqualTo(Mastery.RECORD_ONLY);
    }

    @Test
    void 只收录的类型优先于暂停_改过来时保留的调度状态也不看() {
        assertThat(Mastery.of(KnowledgePointType.SYSTEM_DESIGN.isScheduled(false), ACTIVE, null)).isEqualTo(Mastery.RECORD_ONLY);
        assertThat(Mastery.of(KnowledgePointType.EXPERIENCE.isScheduled(false), SUSPENDED, null)).isEqualTo(Mastery.RECORD_ONLY);
        assertThat(Mastery.of(KnowledgePointType.SYSTEM_DESIGN.isScheduled(false), ACTIVE, reviewed(30))).isEqualTo(Mastery.RECORD_ONLY);
    }

    @Test
    void 带源码的个人经历题参与调度_题库来的仍然只收录() {
        assertThat(KnowledgePointType.EXPERIENCE.isScheduled(true)).isTrue();
        assertThat(KnowledgePointType.EXPERIENCE.isScheduled(false)).isFalse();
        // 系统设计带不带源码都不参与调度
        assertThat(KnowledgePointType.SYSTEM_DESIGN.isScheduled(true)).isFalse();
        assertThat(Mastery.of(KnowledgePointType.EXPERIENCE.isScheduled(true), ACTIVE, null)).isEqualTo(Mastery.NEW);
    }

    @Test
    void 只有按稳定性分档的四种算学过() {
        assertThat(Mastery.values()).filteredOn(Mastery::isLearned)
                .containsExactly(Mastery.SOLID, Mastery.FAMILIAR, Mastery.FAIR, Mastery.SHAKY);
    }

    @Test
    void 状态枚举只有三种() {
        // of 分别判断已会和暂停，其他按正常算；状态加了新值时提醒回来看这里的判断
        assertThat(KnowledgePointStatus.values()).containsExactly(ACTIVE, SUSPENDED, KNOWN);
    }
}
