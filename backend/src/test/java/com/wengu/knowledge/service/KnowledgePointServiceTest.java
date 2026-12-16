package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.TestcontainersConfiguration;
import com.wengu.common.exception.BusinessException;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.KnowledgePointSummary;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.SkillPriority;
import com.wengu.knowledge.dto.UpdateKnowledgePointRequest;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.entity.KnowledgePointStatus;
import com.wengu.knowledge.entity.KpRevision;
import com.wengu.knowledge.entity.KpSource;
import com.wengu.knowledge.entity.SkillSource;
import com.wengu.knowledge.entity.TopicSource;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.knowledge.mapper.KpRevisionMapper;
import com.wengu.knowledge.mapper.KpSourceMapper;
import com.wengu.review.entity.CardState;
import com.wengu.review.entity.ReviewLog;
import com.wengu.review.fsrs.Rating;
import com.wengu.review.mapper.CardStateMapper;
import com.wengu.review.mapper.ReviewLogMapper;
import com.wengu.review.service.ReviewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 知识点的查询、编辑、删除、合并（#25，决策 029）。用真实的 MySQL。
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class KnowledgePointServiceTest {

    /** 测试配置里不会真的开始分类（wengu.skill-classification.auto-start=false），只看有没有通知 */
    @MockitoSpyBean
    private SkillClassificationService skillClassificationService;

    private static final long USER_ID = 1L;
    private static final long SOURCE_ID = 900L;

    @Autowired
    private KnowledgePointService service;

    @Autowired
    private KnowledgePointMapper knowledgePointMapper;

    @Autowired
    private KpSourceMapper kpSourceMapper;

    @Autowired
    private KpRevisionMapper revisionMapper;

    @Autowired
    private CardStateMapper cardStateMapper;

    @Autowired
    private ReviewService reviewService;

    @Autowired
    private ReviewLogMapper reviewLogMapper;

    @Autowired
    private JdbcTemplate jdbc;

    /** 按顺序建好的三个知识点：原理机制、原子概念、系统设计（只收录） */
    private long mechanism;
    private long concept;
    private long systemDesign;

    @BeforeEach
    void setUp() {
        cardStateMapper.delete(null);
        reviewLogMapper.delete(null);
        revisionMapper.delete(null);
        kpSourceMapper.delete(null);
        knowledgePointMapper.delete(null);
        List<Long> ids = service.create(USER_ID, SOURCE_ID, List.of(
                new KnowledgePointService.NewKnowledgePoint(KnowledgePointType.MECHANISM, "HashMap 是怎么扩容的？", "要点一", null),
                new KnowledgePointService.NewKnowledgePoint(KnowledgePointType.CONCEPT, "什么是 volatile？", "要点二", null),
                new KnowledgePointService.NewKnowledgePoint(KnowledgePointType.SYSTEM_DESIGN, "如何设计秒杀？", "要点三", null)));
        mechanism = ids.get(0);
        concept = ids.get(1);
        systemDesign = ids.get(2);
    }

    private List<KpRevision> revisions(long kpId) {
        return revisionMapper.selectList(new LambdaQueryWrapper<KpRevision>()
                .eq(KpRevision::getKpId, kpId).orderByAsc(KpRevision::getId));
    }

    private static void assertErrorCode(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private void markDeleted(long kpId) {
        service.delete(USER_ID, List.of(kpId));
    }

    @Test
    void 删除的知识点不在去重上下文中() {
        markDeleted(concept);

        assertThat(service.listTitles(USER_ID)).extracting(DedupContext.Existing::id)
                .containsExactly(mechanism, systemDesign);
    }

    @Test
    void 删除的知识点不进每日计划() {
        markDeleted(concept);

        assertThat(service.activeInOrder(USER_ID, List.of(mechanism, concept)))
                .extracting(KnowledgePointSummary::id).containsExactly(mechanism);
    }

    @Test
    void 技能的档位_图谱里已经没有的算其他_别人的不返回() {
        jdbc.update("INSERT IGNORE INTO user_settings (user_id, daily_new_limit, timezone, day_start_hour)"
                + " VALUES (1, 3, 'Asia/Shanghai', 4)");
        jdbc.update("UPDATE user_settings SET ignored_skills = NULL WHERE user_id = 1");
        long others = service.create(USER_ID + 1, SOURCE_ID, List.of(new KnowledgePointService.NewKnowledgePoint(
                KnowledgePointType.CONCEPT, "别人的", "要点", null))).getFirst();
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .eq(KnowledgePoint::getId, mechanism)
                .set(KnowledgePoint::getSkillSlug, "collections")
                .set(KnowledgePoint::getSkillSource, SkillSource.AI));
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .eq(KnowledgePoint::getId, concept)
                .set(KnowledgePoint::getSkillSlug, "removed-skill")
                .set(KnowledgePoint::getSkillSource, SkillSource.AI));

        assertThat(service.skillPriorities(USER_ID, List.of(mechanism, concept, systemDesign, others)))
                .containsOnly(entry(mechanism, SkillPriority.REQUIRED), entry(concept, SkillPriority.OTHER),
                        entry(systemDesign, SkillPriority.OTHER));
        assertThat(service.skillPriorities(USER_ID, List.of())).isEmpty();
    }

    @Test
    void 删除的知识点不在今天已完成中显示() {
        markDeleted(concept);

        assertThat(service.summaries(USER_ID, List.of(mechanism, concept))).containsOnlyKeys(mechanism);
    }

    @Test
    void 删除的知识点不算进总数() {
        markDeleted(concept);

        assertThat(service.count(USER_ID)).isEqualTo(2);
    }

    @Test
    void 删除的知识点不能再学() {
        markDeleted(concept);

        assertThatThrownBy(() -> service.studyMaterial(USER_ID, concept))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    void 关联材料时跳过删除的知识点() {
        markDeleted(concept);

        service.linkToSource(USER_ID, 901L, List.of(mechanism, concept));

        assertThat(kpSourceMapper.selectList(new LambdaQueryWrapper<KpSource>().eq(KpSource::getSourceId, 901L)))
                .extracting(KpSource::getKpId).containsExactly(mechanism);
    }

    @Test
    void 新知识点的排序接在删除的之后() {
        markDeleted(systemDesign);

        long added = service.create(USER_ID, null, List.of(new KnowledgePointService.NewKnowledgePoint(
                KnowledgePointType.CONCEPT, "什么是 CAS？", "要点四", null))).getFirst();

        // 删除的那个排在第 3，撤销后两个不能重复
        assertThat(knowledgePointMapper.selectById(added).getSortOrder()).isEqualTo(4);
    }

    @Test
    void 编辑后留下修改前的快照() {
        service.update(USER_ID, concept, new UpdateKnowledgePointRequest("  volatile 保证了什么？ ", null, "可见性和有序性"));
        service.update(USER_ID, concept, new UpdateKnowledgePointRequest(null, null, "可见性、有序性，不保证原子性"));

        KnowledgePoint kp = knowledgePointMapper.selectById(concept);
        assertThat(kp.getTitle()).isEqualTo("volatile 保证了什么？");
        assertThat(kp.getSummary()).isEqualTo("可见性、有序性，不保证原子性");
        assertThat(kp.getType()).isEqualTo(KnowledgePointType.CONCEPT);
        // 每次存的都是修改前的内容
        assertThat(revisions(concept)).extracting(KpRevision::getTitle, KpRevision::getSummary).containsExactly(
                tuple("什么是 volatile？", "要点二"),
                tuple("volatile 保证了什么？", "可见性和有序性"));
        assertThat(revisions(concept).getFirst().getUserId()).isEqualTo(USER_ID);
    }

    @Test
    void 没有改动时不留记录() {
        service.update(USER_ID, concept, new UpdateKnowledgePointRequest("什么是 volatile？", KnowledgePointType.CONCEPT, " 要点二 "));
        service.update(USER_ID, concept, new UpdateKnowledgePointRequest(null, null, null));

        assertThat(revisions(concept)).isEmpty();
    }

    private UpdateKnowledgePointRequest skill(String skill) {
        return new UpdateKnowledgePointRequest(null, null, null, skill);
    }

    @Test
    void 改技能后来源记为用户_不留修改记录() {
        service.update(USER_ID, concept, skill("concurrency"));
        KnowledgePoint kp = knowledgePointMapper.selectById(concept);
        assertThat(kp.getSkillSlug()).isEqualTo("concurrency");
        assertThat(kp.getSkillSource()).isEqualTo(SkillSource.USER);

        service.update(USER_ID, concept, skill("other"));
        assertThat(knowledgePointMapper.selectById(concept).getSkillSlug()).isNull();
        assertThat(knowledgePointMapper.selectById(concept).getSkillSource()).isEqualTo(SkillSource.USER);

        service.update(USER_ID, concept, skill("project"));
        assertThat(knowledgePointMapper.selectById(concept).getSkillSlug()).isEqualTo("project");
        assertThat(revisions(concept)).isEmpty();
    }

    @Test
    void 技能和现在相同时不算改_AI分的不变成用户改的() {
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getSkillSlug, "jvm").set(KnowledgePoint::getSkillSource, SkillSource.AI)
                .eq(KnowledgePoint::getId, concept));

        service.update(USER_ID, concept, new UpdateKnowledgePointRequest("什么是 volatile？", null, "要点二", "jvm"));

        assertThat(knowledgePointMapper.selectById(concept).getSkillSource()).isEqualTo(SkillSource.AI);
    }

    @Test
    void 同时改内容和技能() {
        service.update(USER_ID, concept, new UpdateKnowledgePointRequest("volatile 保证了什么？", null, null, "concurrency"));

        KnowledgePoint kp = knowledgePointMapper.selectById(concept);
        assertThat(kp.getTitle()).isEqualTo("volatile 保证了什么？");
        assertThat(kp.getSkillSlug()).isEqualTo("concurrency");
        assertThat(revisions(concept)).hasSize(1);
    }

    @Test
    void 技能不存在或者改成还没分时报错() {
        assertErrorCode(() -> service.update(USER_ID, concept, skill("frontend")), ErrorCode.BAD_REQUEST);
        assertErrorCode(() -> service.update(USER_ID, concept, skill("unclassified")), ErrorCode.BAD_REQUEST);
        assertThat(knowledgePointMapper.selectById(concept).getSkillSource()).isNull();
    }

    /** 直接改库里的技能和主题 */
    private void classified(long kpId, String skill, String topic, TopicSource topicSource) {
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getSkillSlug, skill).set(KnowledgePoint::getSkillSource, SkillSource.AI)
                .set(KnowledgePoint::getTopicSlug, topic).set(KnowledgePoint::getTopicSource, topicSource)
                .eq(KnowledgePoint::getId, kpId));
    }

    private UpdateKnowledgePointRequest topic(String skill, String topic) {
        return new UpdateKnowledgePointRequest(null, null, null, skill, topic);
    }

    @Test
    void 改主题后来源记为用户_没分主题存空值() {
        classified(concept, "concurrency", null, null);

        service.update(USER_ID, concept, topic(null, "concurrency.jmm"));
        assertThat(knowledgePointMapper.selectById(concept))
                .extracting(KnowledgePoint::getTopicSlug, KnowledgePoint::getTopicSource)
                .containsExactly("concurrency.jmm", TopicSource.USER);

        service.update(USER_ID, concept, topic(null, "none"));
        assertThat(knowledgePointMapper.selectById(concept))
                .extracting(KnowledgePoint::getTopicSlug, KnowledgePoint::getTopicSource)
                .containsExactly(null, TopicSource.USER);
        assertThat(revisions(concept)).isEmpty();
    }

    @Test
    void 主题和现在相同时不算改() {
        classified(concept, "concurrency", "concurrency.jmm", TopicSource.AI);

        service.update(USER_ID, concept, topic("concurrency", "concurrency.jmm"));

        assertThat(knowledgePointMapper.selectById(concept).getTopicSource()).isEqualTo(TopicSource.AI);
    }

    @Test
    void 改技能没选主题时主题清空_等后台重新选() {
        classified(concept, "jvm", "jvm.memory", TopicSource.USER);

        service.update(USER_ID, concept, skill("concurrency"));

        assertThat(knowledgePointMapper.selectById(concept))
                .extracting(KnowledgePoint::getSkillSlug, KnowledgePoint::getTopicSlug, KnowledgePoint::getTopicSource)
                .containsExactly("concurrency", null, null);
        verify(skillClassificationService).onSkillChanged(USER_ID);
    }

    @Test
    void 选了主题或者改成没有主题的技能时不用重新选() {
        classified(concept, "jvm", "jvm.memory", TopicSource.AI);
        clearInvocations(skillClassificationService);

        service.update(USER_ID, concept, topic("concurrency", "concurrency.jmm"));
        service.update(USER_ID, concept, skill("project"));

        verify(skillClassificationService, never()).onSkillChanged(USER_ID);
    }

    @Test
    void 改技能同时选了主题_主题要属于新技能() {
        classified(concept, "jvm", "jvm.memory", TopicSource.AI);

        assertErrorCode(() -> service.update(USER_ID, concept, topic("concurrency", "jvm.memory")), ErrorCode.BAD_REQUEST);
        service.update(USER_ID, concept, topic("concurrency", "concurrency.jmm"));

        assertThat(knowledgePointMapper.selectById(concept))
                .extracting(KnowledgePoint::getSkillSlug, KnowledgePoint::getTopicSlug, KnowledgePoint::getTopicSource)
                .containsExactly("concurrency", "concurrency.jmm", TopicSource.USER);
    }

    @Test
    void 项目经历和其他没有主题() {
        classified(concept, "jvm", "jvm.memory", TopicSource.AI);

        assertErrorCode(() -> service.update(USER_ID, concept, topic("project", "none")), ErrorCode.BAD_REQUEST);
        service.update(USER_ID, concept, skill("other"));

        assertThat(knowledgePointMapper.selectById(concept))
                .extracting(KnowledgePoint::getTopicSlug, KnowledgePoint::getTopicSource)
                .containsExactly(null, null);
        assertErrorCode(() -> service.update(USER_ID, concept, topic(null, "none")), ErrorCode.BAD_REQUEST);
    }

    @Test
    void 主题不能改成还没分() {
        classified(concept, "jvm", null, null);

        assertErrorCode(() -> service.update(USER_ID, concept, topic(null, "unclassified")), ErrorCode.BAD_REQUEST);
    }

    @Test
    void 标题或要点为空和标题过长时不改() {
        assertErrorCode(() -> service.update(USER_ID, concept, new UpdateKnowledgePointRequest("  ", null, null)), ErrorCode.BAD_REQUEST);
        assertErrorCode(() -> service.update(USER_ID, concept, new UpdateKnowledgePointRequest(null, null, " \n ")), ErrorCode.BAD_REQUEST);
        assertErrorCode(() -> service.update(USER_ID, concept, new UpdateKnowledgePointRequest("问".repeat(501), null, null)), ErrorCode.BAD_REQUEST);

        assertThat(knowledgePointMapper.selectById(concept).getTitle()).isEqualTo("什么是 volatile？");
        assertThat(revisions(concept)).isEmpty();
    }

    @Test
    void 不能编辑删除的和别人的知识点() {
        markDeleted(concept);
        UpdateKnowledgePointRequest request = new UpdateKnowledgePointRequest("新标题", null, null);

        assertErrorCode(() -> service.update(USER_ID, concept, request), ErrorCode.NOT_FOUND);
        assertErrorCode(() -> service.update(USER_ID + 1, mechanism, request), ErrorCode.NOT_FOUND);
        assertErrorCode(() -> service.update(USER_ID, 999_999L, request), ErrorCode.NOT_FOUND);
    }

    @Test
    void 改成只收录的类型后不进每日计划_改回来进度还在() {
        reviewService.rate(USER_ID, concept, null, Rating.GOOD, null);
        CardState reviewed = cardStateMapper.selectById(concept);

        service.update(USER_ID, concept, new UpdateKnowledgePointRequest(null, KnowledgePointType.EXPERIENCE, null));
        assertThat(service.activeInOrder(USER_ID, List.of(mechanism, concept)))
                .extracting(KnowledgePointSummary::id).containsExactly(mechanism);
        assertThat(cardStateMapper.selectById(concept)).isNotNull();

        service.update(USER_ID, concept, new UpdateKnowledgePointRequest(null, KnowledgePointType.CONCEPT, null));
        assertThat(service.activeInOrder(USER_ID, List.of(mechanism, concept)))
                .extracting(KnowledgePointSummary::id).containsExactly(mechanism, concept);
        assertThat(cardStateMapper.selectById(concept).getLastReview()).isEqualTo(reviewed.getLastReview());
    }

    @Test
    void 只收录的改成能学的类型后作为新知识进每日计划() {
        assertThat(cardStateMapper.selectById(systemDesign)).isNull();

        service.update(USER_ID, systemDesign, new UpdateKnowledgePointRequest(null, KnowledgePointType.MECHANISM, null));

        CardState card = cardStateMapper.selectById(systemDesign);
        assertThat(card.getLastReview()).isNull();
        assertThat(card.getUserId()).isEqualTo(USER_ID);
        assertThat(service.activeInOrder(USER_ID, List.of(systemDesign)))
                .extracting(KnowledgePointSummary::id).containsExactly(systemDesign);
    }
    @Test
    void 暂停后不进每日计划_恢复后回来_进度不动() {
        reviewService.rate(USER_ID, concept, null, Rating.GOOD, null);
        CardState reviewed = cardStateMapper.selectById(concept);

        service.suspend(USER_ID, List.of(concept, concept));
        assertThat(knowledgePointMapper.selectById(concept).getStatus()).isEqualTo(KnowledgePointStatus.SUSPENDED);
        assertThat(service.activeInOrder(USER_ID, List.of(mechanism, concept)))
                .extracting(KnowledgePointSummary::id).containsExactly(mechanism);
        // 暂停的仍在去重上下文中
        assertThat(service.listTitles(USER_ID)).extracting(DedupContext.Existing::id).contains(concept);

        service.resume(USER_ID, List.of(concept));
        assertThat(service.activeInOrder(USER_ID, List.of(mechanism, concept)))
                .extracting(KnowledgePointSummary::id).containsExactly(mechanism, concept);
        assertThat(cardStateMapper.selectById(concept).getDue()).isEqualTo(reviewed.getDue());
    }

    @Test
    void 已会后不进每日计划_和暂停互相覆盖_恢复后进度不动() {
        reviewService.rate(USER_ID, concept, null, Rating.GOOD, null);
        CardState reviewed = cardStateMapper.selectById(concept);

        service.markKnown(USER_ID, List.of(concept, concept));
        assertThat(knowledgePointMapper.selectById(concept).getStatus()).isEqualTo(KnowledgePointStatus.KNOWN);
        assertThat(service.activeInOrder(USER_ID, List.of(mechanism, concept)))
                .extracting(KnowledgePointSummary::id).containsExactly(mechanism);
        // 已经是已会的照样成功
        service.markKnown(USER_ID, List.of(concept));

        // 互斥：后标的覆盖前面的
        service.suspend(USER_ID, List.of(concept));
        assertThat(knowledgePointMapper.selectById(concept).getStatus()).isEqualTo(KnowledgePointStatus.SUSPENDED);
        service.markKnown(USER_ID, List.of(concept));
        assertThat(knowledgePointMapper.selectById(concept).getStatus()).isEqualTo(KnowledgePointStatus.KNOWN);

        // 恢复共用 resume，复习进度没动过
        service.resume(USER_ID, List.of(concept));
        assertThat(service.activeInOrder(USER_ID, List.of(mechanism, concept)))
                .extracting(KnowledgePointSummary::id).containsExactly(mechanism, concept);
        assertThat(cardStateMapper.selectById(concept).getDue()).isEqualTo(reviewed.getDue());
        assertThat(cardStateMapper.selectById(concept).getStability()).isEqualTo(reviewed.getStability());
    }

    @Test
    void 撤销删除后状态和进度原样回来() {
        reviewService.rate(USER_ID, concept, null, Rating.GOOD, null);
        CardState reviewed = cardStateMapper.selectById(concept);
        service.suspend(USER_ID, List.of(concept));

        service.delete(USER_ID, List.of(concept, mechanism));
        assertThat(service.count(USER_ID)).isEqualTo(1);

        service.restore(USER_ID, List.of(concept, mechanism));
        KnowledgePoint kp = knowledgePointMapper.selectById(concept);
        assertThat(kp.getDeletedAt()).isNull();
        // 删除前是暂停的，撤销后还是暂停
        assertThat(kp.getStatus()).isEqualTo(KnowledgePointStatus.SUSPENDED);
        assertThat(cardStateMapper.selectById(concept).getDue()).isEqualTo(reviewed.getDue());
        assertThat(service.count(USER_ID)).isEqualTo(3);
        assertThat(service.activeInOrder(USER_ID, List.of(mechanism))).hasSize(1);
    }

    @Test
    void 批量中有一个不符合时整批不执行() {
        markDeleted(systemDesign);

        // 已删除的、别人的、不存在的
        assertErrorCode(() -> service.suspend(USER_ID, List.of(concept, systemDesign)), ErrorCode.NOT_FOUND);
        assertErrorCode(() -> service.markKnown(USER_ID, List.of(concept, systemDesign)), ErrorCode.NOT_FOUND);
        assertErrorCode(() -> service.markKnown(USER_ID + 1, List.of(concept)), ErrorCode.NOT_FOUND);
        assertErrorCode(() -> service.delete(USER_ID + 1, List.of(concept)), ErrorCode.NOT_FOUND);
        assertErrorCode(() -> service.delete(USER_ID, List.of(concept, 999_999L)), ErrorCode.NOT_FOUND);
        // 没删除的不能撤销
        assertErrorCode(() -> service.restore(USER_ID, List.of(systemDesign, concept)), ErrorCode.NOT_FOUND);

        assertThat(knowledgePointMapper.selectById(concept).getStatus()).isEqualTo(KnowledgePointStatus.ACTIVE);
        assertThat(knowledgePointMapper.selectById(concept).getDeletedAt()).isNull();
        assertThat(knowledgePointMapper.selectById(systemDesign).getDeletedAt()).isNotNull();
    }

    @Test
    void 没有选择知识点时400() {
        assertErrorCode(() -> service.suspend(USER_ID, List.of()), ErrorCode.BAD_REQUEST);
        assertErrorCode(() -> service.markKnown(USER_ID, List.of()), ErrorCode.BAD_REQUEST);
        assertErrorCode(() -> service.delete(USER_ID, null), ErrorCode.BAD_REQUEST);
        assertErrorCode(() -> service.restore(USER_ID, Arrays.asList(concept, null)), ErrorCode.BAD_REQUEST);
    }
    private List<Long> sourcesOf(long kpId) {
        return kpSourceMapper.selectList(new LambdaQueryWrapper<KpSource>().eq(KpSource::getKpId, kpId))
                .stream().map(KpSource::getSourceId).sorted().toList();
    }

    @Test
    void 合并后来源并到主知识点_被合并的删除并记下去向() {
        kpSourceMapper.insert(KpSource.of(concept, 901L, USER_ID));
        kpSourceMapper.insert(KpSource.of(systemDesign, 901L, USER_ID));
        kpSourceMapper.insert(KpSource.of(systemDesign, 902L, USER_ID));
        KnowledgePoint before = knowledgePointMapper.selectById(mechanism);

        service.merge(USER_ID, mechanism, List.of(concept, systemDesign));

        // 三个本来都来自 900；901 两个都有，只关联一次
        assertThat(sourcesOf(mechanism)).containsExactly(SOURCE_ID, 901L, 902L);
        for (long id : List.of(concept, systemDesign)) {
            KnowledgePoint kp = knowledgePointMapper.selectById(id);
            assertThat(kp.getDeletedAt()).isNotNull();
            assertThat(kp.getMergedInto()).isEqualTo(mechanism);
        }
        KnowledgePoint primary = knowledgePointMapper.selectById(mechanism);
        assertThat(primary.getTitle()).isEqualTo(before.getTitle());
        assertThat(primary.getSummary()).isEqualTo(before.getSummary());
        assertThat(primary.getSortOrder()).isEqualTo(before.getSortOrder());
        assertThat(primary.getDeletedAt()).isNull();
        assertThat(service.listTitles(USER_ID)).extracting(DedupContext.Existing::id).containsExactly(mechanism);
        // 合并没有撤销
        assertErrorCode(() -> service.restore(USER_ID, List.of(concept)), ErrorCode.NOT_FOUND);
    }

    @Test
    void 合并保留主知识点的进度_被合并的学习记录不搬() {
        reviewService.rate(USER_ID, mechanism, null, Rating.GOOD, null);
        reviewService.rate(USER_ID, concept, null, Rating.AGAIN, null);
        CardState primaryCard = cardStateMapper.selectById(mechanism);

        service.merge(USER_ID, mechanism, List.of(concept));

        assertThat(cardStateMapper.selectById(mechanism).getDue()).isEqualTo(primaryCard.getDue());
        assertThat(reviewLogMapper.selectList(new LambdaQueryWrapper<ReviewLog>().eq(ReviewLog::getKpId, concept)))
                .hasSize(1);
        assertThat(reviewLogMapper.selectList(new LambdaQueryWrapper<ReviewLog>().eq(ReviewLog::getKpId, mechanism)))
                .hasSize(1);
        // 被合并的不再进每日计划
        assertThat(service.activeInOrder(USER_ID, List.of(mechanism, concept)))
                .extracting(KnowledgePointSummary::id).containsExactly(mechanism);
    }

    @Test
    void 再次合并时之前并进来的改指向新的主知识点() {
        service.merge(USER_ID, mechanism, List.of(concept));

        service.merge(USER_ID, systemDesign, List.of(mechanism));

        assertThat(knowledgePointMapper.selectById(concept).getMergedInto()).isEqualTo(systemDesign);
        assertThat(knowledgePointMapper.selectById(mechanism).getMergedInto()).isEqualTo(systemDesign);
    }

    @Test
    void 合并的参数不对时都不执行() {
        assertErrorCode(() -> service.merge(USER_ID, null, List.of(concept)), ErrorCode.BAD_REQUEST);
        assertErrorCode(() -> service.merge(USER_ID, mechanism, List.of()), ErrorCode.BAD_REQUEST);
        assertErrorCode(() -> service.merge(USER_ID, mechanism, List.of(concept, mechanism)), ErrorCode.BAD_REQUEST);
        assertErrorCode(() -> service.merge(USER_ID + 1, mechanism, List.of(concept)), ErrorCode.NOT_FOUND);
        markDeleted(systemDesign);
        assertErrorCode(() -> service.merge(USER_ID, systemDesign, List.of(concept)), ErrorCode.NOT_FOUND);
        assertErrorCode(() -> service.merge(USER_ID, mechanism, List.of(concept, systemDesign)), ErrorCode.NOT_FOUND);

        assertThat(knowledgePointMapper.selectById(concept).getDeletedAt()).isNull();
        assertThat(sourcesOf(mechanism)).containsExactly(SOURCE_ID);
    }
}
