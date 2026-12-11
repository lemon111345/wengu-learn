package com.wengu.knowledge.dto;

import com.wengu.knowledge.entity.KnowledgePointStatus;
import com.wengu.review.dto.CardProgress;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.List;

import static com.wengu.knowledge.entity.KnowledgePointStatus.ACTIVE;
import static com.wengu.knowledge.entity.KnowledgePointStatus.KNOWN;
import static com.wengu.knowledge.entity.KnowledgePointStatus.SUSPENDED;
import static org.assertj.core.api.Assertions.assertThat;

/** 技能页的状态（#141，决策 049 第 3 节、决策 055 第 5 节）。 */
class SkillStatusTest {

    private static final Instant NOW = Instant.parse("2026-12-11T08:00:00Z");

    private static CardProgress reviewed(double stability, double retrievability) {
        return new CardProgress(1, stability, NOW, NOW, retrievability);
    }

    @ParameterizedTest
    @CsvSource({
            "30, 0.95, SOLID",
            "21, 0.8, SOLID",
            "20.9, 0.95, LEARNED",
            "1, 0.8, LEARNED",
            // 变暗先于牢固：记得再牢，太久没复习也算变暗
            "30, 0.79, DIMMED",
            "1, 0.79, DIMMED"})
    void 学过的先看可提取率再看稳定性(double stability, double retrievability, SkillStatus expected) {
        assertThat(SkillStatus.of(true, ACTIVE, reviewed(stability, retrievability))).isEqualTo(expected);
    }

    @Test
    void 没复习过的是没学_不会因为可提取率是0算成变暗() {
        assertThat(SkillStatus.of(true, ACTIVE, new CardProgress(1, null, NOW, null, 0))).isEqualTo(SkillStatus.NEW);
        assertThat(SkillStatus.of(true, ACTIVE, null)).isEqualTo(SkillStatus.NEW);
    }

    @Test
    void 已会最先判断_学没学过都算() {
        assertThat(SkillStatus.of(true, KNOWN, null)).isEqualTo(SkillStatus.KNOWN);
        assertThat(SkillStatus.of(true, KNOWN, reviewed(30, 0.1))).isEqualTo(SkillStatus.KNOWN);
    }

    @Test
    void 暂停的照常判断() {
        assertThat(SkillStatus.of(true, SUSPENDED, null)).isEqualTo(SkillStatus.NEW);
        assertThat(SkillStatus.of(true, SUSPENDED, reviewed(30, 0.5))).isEqualTo(SkillStatus.DIMMED);
    }

    @Test
    void 不参与调度的都是只收录() {
        for (KnowledgePointStatus status : KnowledgePointStatus.values()) {
            assertThat(SkillStatus.of(false, status, reviewed(30, 0.95))).isEqualTo(SkillStatus.RECORD_ONLY);
        }
    }

    @Test
    void 总数不算只收录的_每种状态都有数量() {
        SkillProgress progress = SkillProgress.of(List.of(SkillStatus.SOLID, SkillStatus.NEW, SkillStatus.NEW,
                SkillStatus.RECORD_ONLY));

        assertThat(progress.total()).isEqualTo(3);
        assertThat(progress.counts()).containsOnlyKeys(SkillStatus.values())
                .containsEntry(SkillStatus.NEW, 2)
                .containsEntry(SkillStatus.RECORD_ONLY, 1)
                .containsEntry(SkillStatus.DIMMED, 0);
    }
}
