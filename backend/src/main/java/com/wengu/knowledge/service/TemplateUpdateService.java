package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.common.exception.BusinessException;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.ConfirmUpdatesRequest;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.TemplateUpdate;
import com.wengu.knowledge.dto.UpdateDecision;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.entity.KpRevision;
import com.wengu.knowledge.entity.TopicSource;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.knowledge.mapper.KpRevisionMapper;
import com.wengu.skill.dto.Template;
import com.wengu.skill.service.SkillService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 官方题改了要点之后，提示已经加入的用户（#189，决策 064）。
 * <p>
 * 加入官方题时在知识点上记了版本，和官方题现在的版本一比就知道有没有更新，不另外存状态：
 * 处理过之后把版本记成最新，就不再提示，官方再改又会出现。内容由用户决定换不换，学习进度都不动。
 */
@Service
public class TemplateUpdateService {

    static final String STALE = "知识点或官方题有了变化，请刷新后再确认";

    private final KnowledgePointMapper knowledgePointMapper;
    private final KpRevisionMapper revisionMapper;
    private final SkillService skillService;
    private final Clock clock;

    public TemplateUpdateService(KnowledgePointMapper knowledgePointMapper, KpRevisionMapper revisionMapper,
                                 SkillService skillService, Clock clock) {
        this.knowledgePointMapper = knowledgePointMapper;
        this.revisionMapper = revisionMapper;
        this.skillService = skillService;
        this.clock = clock;
    }

    /** 还没处理的更新，按学习顺序；没有时为空 */
    public List<TemplateUpdate> pending(long userId) {
        List<KnowledgePoint> behind = knowledgePointMapper.selectList(adopted(userId)
                        .orderByAsc(KnowledgePoint::getSortOrder)
                        .orderByAsc(KnowledgePoint::getId))
                .stream().filter(kp -> newer(kp).isPresent()).toList();
        Set<Long> untouched = untouched(behind);
        return behind.stream().map(kp -> {
            Template template = newer(kp).orElseThrow();
            return new TemplateUpdate(kp.getId(), kp.getTitle(), kp.getType(), kp.getSummary(), template,
                    changesSince(template, kp.getTemplateVersion()),
                    untouched.contains(kp.getId()) ? UpdateDecision.REPLACE : UpdateDecision.KEEP);
        }).toList();
    }

    /**
     * 按用户的决定处理，要么全部生效，要么都不生效。
     *
     * @return 处理之后还剩下的更新
     * @throws BusinessException 一道都没写、缺字段、同一道写了两次时为 BAD_REQUEST；
     *                           知识点删了、官方又改了、已经处理过时为 CONFLICT
     */
    @Transactional
    public List<TemplateUpdate> confirm(long userId, ConfirmUpdatesRequest request) {
        List<ConfirmUpdatesRequest.Item> items = valid(request);
        // 按 id 的顺序加锁，两个请求同时进来时后一个等前一个做完，再按最新的版本判断
        Map<Long, KnowledgePoint> kps = knowledgePointMapper.selectList(adopted(userId)
                        .in(KnowledgePoint::getId, items.stream().map(ConfirmUpdatesRequest.Item::kpId).toList())
                        .orderByAsc(KnowledgePoint::getId)
                        .last("FOR UPDATE"))
                .stream().collect(Collectors.toMap(KnowledgePoint::getId, Function.identity()));
        Set<Long> untouched = untouched(kps.values());
        Instant now = Instant.now(clock);
        for (ConfirmUpdatesRequest.Item item : items) {
            KnowledgePoint kp = kps.get(item.kpId());
            Template template = kp == null ? null : newer(kp).orElse(null);
            if (template == null || template.version() != item.version()) {
                throw new BusinessException(ErrorCode.CONFLICT, STALE);
            }
            LambdaUpdateWrapper<KnowledgePoint> update = new LambdaUpdateWrapper<KnowledgePoint>()
                    .set(KnowledgePoint::getTemplateVersion, template.version())
                    .eq(KnowledgePoint::getId, kp.getId());
            if (item.decision() == UpdateDecision.REPLACE) {
                replace(update, kp, template, untouched.contains(kp.getId()), now);
            }
            knowledgePointMapper.update(update);
        }
        return pending(userId);
    }

    /**
     * 换成官方现在的内容。用户自己写的内容会被盖掉时，和手动编辑一样先存一份快照；
     * 原样复制来、没改过的不存：那是官方的旧内容，仓库的历史里就有，不存也让它以后仍然算“没改过”，下次更新照样默认换成官方的。
     */
    private void replace(LambdaUpdateWrapper<KnowledgePoint> update, KnowledgePoint kp, Template template,
                         boolean untouched, Instant now) {
        if (!untouched) {
            revisionMapper.insert(KpRevision.before(kp, now));
        }
        update.set(KnowledgePoint::getTitle, template.title())
                .set(KnowledgePoint::getType, KnowledgePointType.valueOf(template.type()))
                .set(KnowledgePoint::getSummary, template.summary())
                .set(KnowledgePoint::getUpdatedAt, now)
                // 主题是跟着官方题来的才一起换，用户自己选的不动
                .set(kp.getTopicSource() == TopicSource.TEMPLATE, KnowledgePoint::getTopicSlug, template.topic());
    }

    /** 加入过的官方题对应的知识点，没删除的 */
    private static LambdaQueryWrapper<KnowledgePoint> adopted(long userId) {
        return new LambdaQueryWrapper<KnowledgePoint>()
                .eq(KnowledgePoint::getUserId, userId)
                .isNull(KnowledgePoint::getDeletedAt)
                .isNotNull(KnowledgePoint::getTemplateSlug);
    }

    /** 比知识点上记的版本新的官方题；没有更新、官方题撤下了时为空 */
    private Optional<Template> newer(KnowledgePoint kp) {
        return skillService.findTemplate(kp.getTemplateSlug()).filter(t -> t.version() > kp.getTemplateVersion());
    }

    /** 从第 version 版之后改了什么：changes 的第一句对应第 2 版 */
    private static List<String> changesSince(Template template, int version) {
        return template.changes().subList(version - 1, template.changes().size());
    }

    /** 其中原样复制来、之后没改过内容的：不是从草稿来的（关联的都是用户自己的题），也没有修改记录 */
    private Set<Long> untouched(Collection<KnowledgePoint> kps) {
        Set<Long> copied = kps.stream().filter(kp -> kp.getDraftItemId() == null).map(KnowledgePoint::getId)
                .collect(Collectors.toSet());
        if (!copied.isEmpty()) {
            revisionMapper.selectList(new LambdaQueryWrapper<KpRevision>()
                            .select(KpRevision::getKpId)
                            .in(KpRevision::getKpId, copied))
                    .forEach(revision -> copied.remove(revision.getKpId()));
        }
        return copied;
    }

    private static List<ConfirmUpdatesRequest.Item> valid(ConfirmUpdatesRequest request) {
        List<ConfirmUpdatesRequest.Item> items = request == null || request.items() == null ? List.of() : request.items();
        if (items.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "没有要处理的题");
        }
        if (items.stream().anyMatch(i -> i == null || i.kpId() == null || i.version() == null || i.decision() == null)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "每道题都要写明 kpId、version 和 decision");
        }
        if (items.stream().map(ConfirmUpdatesRequest.Item::kpId).distinct().count() != items.size()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "同一道题写了两次");
        }
        return items;
    }
}
