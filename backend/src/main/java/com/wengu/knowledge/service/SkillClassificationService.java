package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.SkillClassificationStatus;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.entity.SkillSource;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.llm.service.LlmException;
import com.wengu.skill.service.SkillService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 给知识点分技能（#140，决策 049 第 5 节、决策 057）：在后台把一个用户所有还没分的知识点分完。
 * <ul>
 *   <li>个人经历类（包括源码抽出的）按规则归项目经历，不调用模型</li>
 *   <li>其余每 {@value #BATCH_SIZE} 个一组交给 {@link SkillClassifier}</li>
 * </ul>
 * 每次都处理“所有还没分的”，而不是只处理刚确认的那几个：上次失败漏下的，下次触发时顺带补上，不需要任务表。
 * 运行状态（在跑、上次的错误）只放在内存里，重启就丢；没分的知识点还在库里，下次触发照样会分。
 * <p>
 * 后台线程里读不到 CurrentUser，用户 id 一律由调用方传入（决策 013）。
 */
@Service
public class SkillClassificationService {

    private static final Logger log = LoggerFactory.getLogger(SkillClassificationService.class);

    /** 一次请求最多这么多个知识点（决策 049 第 5 节） */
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
    private final TaskExecutor executor;
    private final boolean onConfirm;

    public SkillClassificationService(KnowledgePointMapper knowledgePointMapper, SkillClassifier classifier,
                                      @Qualifier("skillClassificationExecutor") TaskExecutor executor,
                                      @Value("${wengu.skill-classification.on-confirm:true}") boolean onConfirm) {
        this.knowledgePointMapper = knowledgePointMapper;
        this.classifier = classifier;
        this.executor = executor;
        this.onConfirm = onConfirm;
    }

    /**
     * 新知识点生成后调用（确认草稿、学习缺口自动确认）。必须在知识点所在的事务提交之后调用，否则后台读不到。
     * 配置 wengu.skill-classification.on-confirm=false 时什么都不做：测试里确认草稿的地方很多，不需要都去分技能。
     */
    public void onKnowledgePointsCreated(long userId) {
        if (onConfirm) {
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

    /** 还没分的数量、是不是在分、上一次的错误 */
    public SkillClassificationStatus status(long userId) {
        Status status = statuses.getOrDefault(userId, IDLE);
        int unclassified = Math.toIntExact(knowledgePointMapper.selectCount(unclassifiedOf(userId)));
        return new SkillClassificationStatus(unclassified, status.running(), status.error());
    }

    /** 在后台线程中执行；测试直接调用 */
    void run(long userId) {
        String error;
        try {
            error = classifyAll(userId);
        } catch (RuntimeException e) {
            // 模型调用的异常在 classifyAll 里已经处理，走到这里的是写库这类意外错误
            log.error("分技能出错: userId={}", userId, e);
            error = UNEXPECTED;
        }
        statuses.put(userId, new Status(false, error));
    }

    /**
     * 把这个用户还没分的知识点都分掉。
     *
     * @return 没分完的原因；全部分完时为 null
     */
    private String classifyAll(long userId) {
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
            Map<Long, String> result;
            try {
                result = classifier.classify(batch);
            } catch (LlmException e) {
                // 模型调用本身出错（Key 不对、超时），后面的组大概率也会失败，不再调用（同抽取，决策 013）
                log.warn("分技能调用模型失败: userId={}, {}", userId, e.getErrorCode());
                return e.getErrorCode().getMessage();
            }
            result.forEach((kpId, skill) -> save(userId, kpId, skill, SkillSource.AI));
            if (result.size() < batch.size()) {
                // 漏掉的留在“还没分”，下次再分；这一次先接着分下一组
                error = ErrorCode.LLM_INVALID_OUTPUT.getMessage();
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

    /** 这个用户还没分技能、也没删除的知识点 */
    private static LambdaQueryWrapper<KnowledgePoint> unclassifiedOf(long userId) {
        return new LambdaQueryWrapper<KnowledgePoint>()
                .eq(KnowledgePoint::getUserId, userId)
                .isNull(KnowledgePoint::getDeletedAt)
                .isNull(KnowledgePoint::getSkillSource);
    }
}
