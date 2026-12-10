package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.SkillClassificationStatus;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.entity.SkillSource;
import com.wengu.knowledge.entity.TopicSource;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.llm.service.LlmException;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.service.SkillService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * 给知识点分技能和主题（#140、#157，决策 049 第 5 节、决策 056、057、058）：在后台把一个用户所有还没分的知识点分完。
 * 一个任务分两步：
 * <ol>
 *   <li>分技能：个人经历类（包括源码抽出的）按规则归项目经历，不调用模型；
 *       其余每 {@value #BATCH_SIZE} 个一组交给 {@link SkillClassifier}</li>
 *   <li>分主题：主技能是官方技能、还没分主题的，按技能分组，每组最多 {@value #BATCH_SIZE} 个交给 {@link TopicClassifier}，
 *       只在这个技能自己的主题里选。项目经历、其他没有主题</li>
 * </ol>
 * 每次都处理“所有还没分的”，而不是只处理刚确认的那几个：上次失败漏下的，下次触发时顺带补上，不需要任务表。
 * 运行状态（在跑、上次的错误）只放在内存里，重启就丢；没分的知识点还在库里，下次触发照样会分。
 * <p>
 * 后台线程里读不到 CurrentUser，用户 id 一律由调用方传入（决策 013）。
 */
@Service
public class SkillClassificationService {

    private static final Logger log = LoggerFactory.getLogger(SkillClassificationService.class);

    /** 一次请求最多这么多个知识点（决策 049 第 5 节），分技能和分主题都是 */
    static final int BATCH_SIZE = 40;

    static final String QUEUE_FULL = "等着分技能的任务太多，请稍后重试";

    static final String UNEXPECTED = "分技能时出错，可以重试";

    /** 一个用户的运行状态。error 是上一次没分完的原因，给用户看 */
    private record Status(boolean running, String error) {
    }

    private static final Status IDLE = new Status(false, null);

    private final Map<Long, Status> statuses = new ConcurrentHashMap<>();

    private final KnowledgePointMapper knowledgePointMapper;
    private final SkillClassifier classifier;
    private final TopicClassifier topicClassifier;
    private final SkillService skillService;
    private final TaskExecutor executor;
    private final boolean autoStart;
    /** 有主题的技能：官方技能的 slug */
    private final List<String> officialSkills;

    public SkillClassificationService(KnowledgePointMapper knowledgePointMapper, SkillClassifier classifier,
                                      TopicClassifier topicClassifier, SkillService skillService,
                                      @Qualifier("skillClassificationExecutor") TaskExecutor executor,
                                      @Value("${wengu.skill-classification.auto-start:true}") boolean autoStart) {
        this.knowledgePointMapper = knowledgePointMapper;
        this.classifier = classifier;
        this.topicClassifier = topicClassifier;
        this.skillService = skillService;
        this.executor = executor;
        this.autoStart = autoStart;
        this.officialSkills = skillService.graph().skills().stream().map(Skill::slug).toList();
    }

    /** 新知识点生成后调用（确认草稿、学习缺口自动确认） */
    public void onKnowledgePointsCreated(long userId) {
        autoStart(userId);
    }

    /** 用户改了技能、没选主题时调用（#157）：主题已经清空，在新技能里重新选 */
    public void onSkillChanged(long userId) {
        autoStart(userId);
    }

    /**
     * 由业务操作自动开始。在事务里调用时，等事务提交之后再开始，否则后台读不到刚写的数据。
     * 配置 wengu.skill-classification.auto-start=false 时什么都不做：测试里确认草稿的地方很多，不需要都去分类。
     */
    private void autoStart(long userId) {
        if (!autoStart) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    start(userId);
                }
            });
        } else {
            start(userId);
        }
    }

    /**
     * 开始给这个用户分技能，立刻返回（决策 034 的异步接口）。已经在分时不重复提交。会清掉上一次的错误。
     */
    public SkillClassificationStatus start(long userId) {
        AtomicBoolean submit = new AtomicBoolean();
        statuses.compute(userId, (id, old) -> {
            if (old != null && old.running()) {
                return old;
            }
            submit.set(true);
            return new Status(true, null);
        });
        if (submit.get()) {
            try {
                executor.execute(() -> run(userId));
            } catch (TaskRejectedException e) {
                log.warn("分技能的任务队列已满: userId={}", userId);
                statuses.put(userId, new Status(false, QUEUE_FULL));
            }
        }
        return status(userId);
    }

    /** 还没分技能和主题的数量、是不是在分、上一次的错误 */
    public SkillClassificationStatus status(long userId) {
        Status status = statuses.getOrDefault(userId, IDLE);
        int unclassified = Math.toIntExact(knowledgePointMapper.selectCount(unclassifiedOf(userId)));
        int topicUnclassified = Math.toIntExact(knowledgePointMapper.selectCount(topicUnclassifiedOf(userId)));
        return new SkillClassificationStatus(unclassified, status.running(), status.error(), topicUnclassified);
    }

    /** 在后台线程中执行；测试直接调用 */
    void run(long userId) {
        String error;
        try {
            error = classifyAll(userId);
        } catch (RuntimeException e) {
            // 模型调用的异常在 classifyAll 里已经处理，走到这里的是写库这类意外错误
            log.error("分技能和主题时出错: userId={}", userId, e);
            error = UNEXPECTED;
        }
        statuses.put(userId, new Status(false, error));
    }

    /**
     * 先分技能，再分主题。模型调用本身出错（Key 不对、超时）时停下，后面的都不再调用，第二步也一样会失败（同抽取，决策 013）；
     * 只是有知识点漏掉时，接着往下分。
     *
     * @return 没分完的原因；全部分完时为 null
     */
    private String classifyAll(long userId) {
        try {
            String skillError = classifySkills(userId);
            String topicError = classifyTopics(userId);
            return skillError != null ? skillError : topicError;
        } catch (LlmException e) {
            log.warn("分技能和主题时调用模型失败: userId={}, {}", userId, e.getErrorCode());
            return e.getErrorCode().getMessage();
        }
    }

    /**
     * 把这个用户还没分技能的知识点都分掉。
     *
     * @return 有知识点漏掉时为原因，没有时为 null
     */
    private String classifySkills(long userId) {
        List<KnowledgePoint> pending = knowledgePointMapper.selectList(unclassifiedOf(userId)
                .select(KnowledgePoint::getId, KnowledgePoint::getType, KnowledgePoint::getTitle,
                        KnowledgePoint::getSummary)
                .orderByAsc(KnowledgePoint::getSortOrder)
                .orderByAsc(KnowledgePoint::getId));

        // 个人经历题对应面试里的项目深挖，归项目经历（决策 049 第 1 节）。源码抽出的知识点都是这个类型
        pending.stream()
                .filter(kp -> kp.getType() == KnowledgePointType.EXPERIENCE)
                .forEach(kp -> save(userId, kp.getId(), SkillService.PROJECT, SkillSource.RULE));

        List<SkillClassifier.Candidate> candidates = pending.stream()
                .filter(kp -> kp.getType() != KnowledgePointType.EXPERIENCE)
                .map(kp -> new SkillClassifier.Candidate(kp.getId(), kp.getType(), kp.getTitle(), kp.getSummary()))
                .toList();
        String error = null;
        for (int from = 0; from < candidates.size(); from += BATCH_SIZE) {
            List<SkillClassifier.Candidate> batch = candidates.subList(from, Math.min(from + BATCH_SIZE, candidates.size()));
            Map<Long, String> result = classifier.classify(batch);
            result.forEach((kpId, skill) -> save(userId, kpId, skill, SkillSource.AI));
            if (result.size() < batch.size()) {
                // 漏掉的留在“还没分”，下次再分；这一次先接着分下一组
                error = ErrorCode.LLM_INVALID_OUTPUT.getMessage();
            }
        }
        return error;
    }

    /**
     * 把这个用户主技能是官方技能、还没分主题的知识点都分掉。按技能分组：每次请求只给模型一个技能的主题。
     *
     * @return 有知识点漏掉时为原因，没有时为 null
     */
    private String classifyTopics(long userId) {
        Map<String, List<KnowledgePoint>> bySkill = knowledgePointMapper.selectList(topicUnclassifiedOf(userId)
                        .select(KnowledgePoint::getId, KnowledgePoint::getType, KnowledgePoint::getTitle,
                                KnowledgePoint::getSummary, KnowledgePoint::getSkillSlug)
                        .orderByAsc(KnowledgePoint::getSortOrder)
                        .orderByAsc(KnowledgePoint::getId))
                .stream()
                .collect(Collectors.groupingBy(KnowledgePoint::getSkillSlug, LinkedHashMap::new, Collectors.toList()));
        String error = null;
        for (Map.Entry<String, List<KnowledgePoint>> entry : bySkill.entrySet()) {
            // 只取了官方技能的，一定找得到
            Skill skill = skillService.find(entry.getKey()).orElseThrow();
            List<SkillClassifier.Candidate> candidates = entry.getValue().stream()
                    .map(kp -> new SkillClassifier.Candidate(kp.getId(), kp.getType(), kp.getTitle(), kp.getSummary()))
                    .toList();
            for (int from = 0; from < candidates.size(); from += BATCH_SIZE) {
                List<SkillClassifier.Candidate> batch =
                        candidates.subList(from, Math.min(from + BATCH_SIZE, candidates.size()));
                Map<Long, String> result = topicClassifier.classify(skill, batch);
                result.forEach((kpId, topic) -> saveTopic(userId, kpId, skill.slug(), topic));
                if (result.size() < batch.size()) {
                    error = ErrorCode.LLM_INVALID_OUTPUT.getMessage();
                }
            }
        }
        return error;
    }

    /**
     * 写回一个知识点的技能。只写还没分的：分的过程中用户可能已经在知识库里改过了，不能覆盖。
     *
     * @param skill 接口里的值（官方技能的 slug、project 或 other）
     */
    private void save(long userId, long kpId, String skill, SkillSource source) {
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getSkillSlug, SkillValue.toSlug(skill))
                .set(KnowledgePoint::getSkillSource, source)
                .eq(KnowledgePoint::getId, kpId)
                .eq(KnowledgePoint::getUserId, userId)
                .isNull(KnowledgePoint::getSkillSource));
    }

    /**
     * 写回一个知识点的主题。只写还没分主题、技能也没变的：分的过程中用户可能改了主题，或者把技能改成了别的。
     *
     * @param topic 接口里的值（主题 slug 或 none）
     */
    private void saveTopic(long userId, long kpId, String skill, String topic) {
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getTopicSlug, TopicValue.toSlug(topic))
                .set(KnowledgePoint::getTopicSource, TopicSource.AI)
                .eq(KnowledgePoint::getId, kpId)
                .eq(KnowledgePoint::getUserId, userId)
                .eq(KnowledgePoint::getSkillSlug, skill)
                .isNull(KnowledgePoint::getTopicSource));
    }

    /** 这个用户还没分技能、也没删除的知识点 */
    private static LambdaQueryWrapper<KnowledgePoint> unclassifiedOf(long userId) {
        return new LambdaQueryWrapper<KnowledgePoint>()
                .eq(KnowledgePoint::getUserId, userId)
                .isNull(KnowledgePoint::getDeletedAt)
                .isNull(KnowledgePoint::getSkillSource);
    }

    /** 这个用户主技能是官方技能、还没分主题、也没删除的知识点 */
    private LambdaQueryWrapper<KnowledgePoint> topicUnclassifiedOf(long userId) {
        return new LambdaQueryWrapper<KnowledgePoint>()
                .eq(KnowledgePoint::getUserId, userId)
                .isNull(KnowledgePoint::getDeletedAt)
                .isNotNull(KnowledgePoint::getSkillSource)
                .in(KnowledgePoint::getSkillSlug, officialSkills)
                .isNull(KnowledgePoint::getTopicSource);
    }
}
