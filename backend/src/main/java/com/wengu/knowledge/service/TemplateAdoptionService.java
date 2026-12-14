package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.common.exception.BusinessException;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.AdoptionItem;
import com.wengu.knowledge.dto.ConfirmAdoptionRequest;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.TemplateAdoptionView;
import com.wengu.knowledge.entity.AdoptionDecision;
import com.wengu.knowledge.entity.AdoptionStatus;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.entity.SkillSource;
import com.wengu.knowledge.entity.TemplateAdoption;
import com.wengu.knowledge.entity.TemplateAdoption.Item;
import com.wengu.knowledge.entity.TopicSource;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.knowledge.mapper.TemplateAdoptionMapper;
import com.wengu.knowledge.service.KnowledgePointService.NewKnowledgePoint;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.dto.Template;
import com.wengu.skill.dto.Tier;
import com.wengu.skill.service.SkillService;
import com.wengu.user.service.UserSettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 加入官方题（#144，决策 049 第 8 节、决策 061）：一个技能的核心题，或者整份必会清单。分两步：
 * <ol>
 *   <li>{@link #start}：在后台判断哪些官方题用户已经有了（{@link TemplateMatcher}），结果存进 template_adoption</li>
 *   <li>{@link #confirm}：用户看过、改过之后才生效：已经有了的关联上，内容不动；没有的复制成新知识点，排在待学最前面</li>
 * </ol>
 * 已经加入过的（有没删除的知识点带着它的 slug）不再出现；删掉的不算，再加入时重新复制。
 * <p>
 * 后台线程里读不到 CurrentUser，用户 id 一律由调用方传入（决策 013）。
 */
@Service
public class TemplateAdoptionService {

    private static final Logger log = LoggerFactory.getLogger(TemplateAdoptionService.class);

    static final String QUEUE_FULL = "等着判断的任务太多，请稍后重试";

    static final String UNEXPECTED = "判断时出错，可以重试";

    static final String STALE = "判断之后，知识点或官方题有了变化，请重新判断一次";

    private final TemplateAdoptionMapper adoptionMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final KnowledgePointService knowledgePointService;
    private final TemplateMatcher matcher;
    private final SkillService skillService;
    private final UserSettingsService settingsService;
    private final TaskExecutor executor;
    private final Clock clock;
    private final JsonMapper jsonMapper;
    private final TransactionTemplate transactionTemplate;

    public TemplateAdoptionService(TemplateAdoptionMapper adoptionMapper, KnowledgePointMapper knowledgePointMapper,
                                   KnowledgePointService knowledgePointService, TemplateMatcher matcher,
                                   SkillService skillService, UserSettingsService settingsService,
                                   @Qualifier("templateAdoptionExecutor") TaskExecutor executor, Clock clock,
                                   JsonMapper jsonMapper, TransactionTemplate transactionTemplate) {
        this.adoptionMapper = adoptionMapper;
        this.knowledgePointMapper = knowledgePointMapper;
        this.knowledgePointService = knowledgePointService;
        this.matcher = matcher;
        this.skillService = skillService;
        this.settingsService = settingsService;
        this.executor = executor;
        this.clock = clock;
        this.jsonMapper = jsonMapper;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * 开始判断，立刻返回 status 为 RUNNING 的一次加入（决策 034 的异步接口）。
     * 同一个范围已经在判断时返回那一次；之前判断完没确认的、失败的由这一次代替，删掉。
     * <p>
     * 删除和插入不放在一个事务里：两个请求同时进来时，事务里的间隙锁会互相等待成死锁；
     * 分开执行，最坏只是多判断一次，确认时会检查是不是已经加入过。
     *
     * @param skill 官方技能的 slug；为 null 是整份必会清单
     * @throws BusinessException 没有这个技能时为 BAD_REQUEST；没有可以加入的官方题时为 CONFLICT
     */
    public TemplateAdoptionView start(long userId, String skill) {
        if (skill != null && !skillService.exists(skill)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "没有这个技能：" + skill);
        }
        if (notAdopted(userId, skill).isEmpty()) {
            throw new BusinessException(ErrorCode.CONFLICT, "没有可以加入的官方题，可能已经都加入了");
        }
        TemplateAdoption running = adoptionMapper.selectOne(scope(userId, skill)
                .eq(TemplateAdoption::getStatus, AdoptionStatus.RUNNING)
                .last("LIMIT 1"));
        if (running != null) {
            return toView(running);
        }
        adoptionMapper.delete(scope(userId, skill)
                .in(TemplateAdoption::getStatus, AdoptionStatus.READY, AdoptionStatus.FAILED));
        TemplateAdoption adoption = new TemplateAdoption();
        adoption.setUserId(userId);
        adoption.setSkillSlug(skill);
        adoption.setStatus(AdoptionStatus.RUNNING);
        adoption.setCreatedAt(Instant.now(clock));
        adoptionMapper.insert(adoption);
        submit(adoption.getId());
        return get(userId, adoption.getId());
    }

    /** @throws BusinessException 不存在或不属于这个用户时为 NOT_FOUND */
    public TemplateAdoptionView get(long userId, long id) {
        return toView(owned(userId, id));
    }

    /** 还没确认的，新的在前。刷新页面、换一台设备之后，前端据此接着看 */
    public List<TemplateAdoptionView> unconfirmed(long userId) {
        return adoptionMapper.selectList(new LambdaQueryWrapper<TemplateAdoption>()
                        .eq(TemplateAdoption::getUserId, userId)
                        .ne(TemplateAdoption::getStatus, AdoptionStatus.CONFIRMED)
                        .orderByDesc(TemplateAdoption::getId))
                .stream().map(this::toView).toList();
    }

    /**
     * 确认，在一个事务里完成：
     * <ul>
     *   <li>关联的：在用户的知识点上记官方题，主题改成官方题的主题；标题、要点、复习进度都不动</li>
     *   <li>加入的：原样复制成新知识点，按文件里的顺序排在待学最前面（决策 061 第 4 节）</li>
     * </ul>
     * 判断完到确认之间可能隔了很久，有任何一道对不上现在的情况就整个不执行，让用户重新判断：
     * 官方题改了或撤下了、已经加入过、对上的知识点删除了、换了技能或关联了别的官方题。
     *
     * @throws BusinessException 不存在时为 NOT_FOUND；还没判断完、已经确认过、或结果过时为 CONFLICT；
     *                           用户改的处理方式不合理时为 BAD_REQUEST（见 {@link #decide}）
     */
    public TemplateAdoptionView confirm(long userId, long id, ConfirmAdoptionRequest request) {
        Map<String, AdoptionDecision> changes = request == null || request.decisions() == null ? Map.of()
                : request.decisions();
        transactionTemplate.executeWithoutResult(status -> {
            lockAll(userId);
            TemplateAdoption adoption = owned(userId, id);
            if (adoption.getStatus() != AdoptionStatus.READY) {
                throw new BusinessException(ErrorCode.CONFLICT, adoption.getStatus() == AdoptionStatus.CONFIRMED
                        ? "已经确认过了" : "还没有判断完，不能确认");
            }
            List<Item> decided = decide(items(adoption), changes);
            Map<String, Template> templates = requireFresh(userId, decided);

            decided.stream()
                    .filter(item -> item.decision() == AdoptionDecision.LINKED)
                    .forEach(item -> assign(userId, item.kpId(), templates.get(item.template())));
            copy(userId, decided.stream()
                    .filter(item -> item.decision() == AdoptionDecision.ADDED)
                    .map(item -> templates.get(item.template()))
                    .toList());

            adoption.setItems(jsonMapper.writeValueAsString(decided));
            adoption.setStatus(AdoptionStatus.CONFIRMED);
            adoption.setConfirmedAt(Instant.now(clock));
            adoptionMapper.updateById(adoption);
        });
        return get(userId, id);
    }

    private void submit(long id) {
        try {
            executor.execute(() -> run(id));
        } catch (TaskRejectedException e) {
            log.warn("判断官方题的任务队列已满: adoptionId={}", id);
            TemplateAdoption adoption = new TemplateAdoption();
            adoption.setId(id);
            fail(adoption, QUEUE_FULL);
        }
    }

    /** 在后台线程中执行；测试直接调用 */
    void run(long id) {
        TemplateAdoption adoption = adoptionMapper.selectById(id);
        try {
            judge(adoption);
        } catch (BusinessException e) {
            // 模型调用出错（LlmException），或者两次的输出都不合格
            log.warn("判断官方题失败: adoptionId={}, {}", id, e.getErrorCode(), e);
            fail(adoption, e.getErrorCode().getMessage());
        } catch (RuntimeException e) {
            log.error("判断官方题时出错: adoptionId={}", id, e);
            fail(adoption, UNEXPECTED);
        }
    }

    /**
     * 一个技能一个技能地判断，每次只给模型看这个技能的官方题和用户在这个技能下的题。
     * 任何一个技能出错，整次都算失败：只确认一部分技能，用户分不清哪些没有判断过。
     */
    private void judge(TemplateAdoption adoption) {
        long userId = adoption.getUserId();
        Map<String, List<Template>> bySkill = notAdopted(userId, adoption.getSkillSlug()).stream()
                .collect(Collectors.groupingBy(Template::skill, LinkedHashMap::new, Collectors.toList()));
        List<Item> items = new ArrayList<>();
        int promptTokens = 0;
        int completionTokens = 0;
        for (Map.Entry<String, List<Template>> entry : bySkill.entrySet()) {
            List<TemplateMatcher.Existing> existing = knowledgePointMapper.selectList(linkable(userId)
                            .eq(KnowledgePoint::getSkillSlug, entry.getKey())
                            .orderByAsc(KnowledgePoint::getSortOrder)
                            .orderByAsc(KnowledgePoint::getId))
                    .stream()
                    .map(kp -> new TemplateMatcher.Existing(kp.getId(), kp.getTitle(), kp.getSummary()))
                    .toList();
            Map<String, TemplateMatcher.Closest> closest = Map.of();
            if (!existing.isEmpty()) {
                TemplateMatcher.Result result = matcher.match(skillService.find(entry.getKey()).orElseThrow(),
                        entry.getValue(), existing);
                closest = result.closest();
                promptTokens += result.promptTokens();
                completionTokens += result.completionTokens();
                adoption.setModel(result.model());
                adoption.setPromptVersion(TemplateMatcher.PROMPT_VERSION);
            }
            for (Template template : entry.getValue()) {
                TemplateMatcher.Closest found = closest.get(template.slug());
                items.add(found == null
                        ? new Item(template.slug(), template.version(), null, List.of(), false, null)
                        : new Item(template.slug(), template.version(), found.kpId(), found.missing(), found.same(), null));
            }
        }
        adoption.setItems(jsonMapper.writeValueAsString(items));
        adoption.setPromptTokens(promptTokens);
        adoption.setCompletionTokens(completionTokens);
        adoption.setStatus(AdoptionStatus.READY);
        adoption.setFinishedAt(Instant.now(clock));
        adoptionMapper.updateById(adoption);
    }

    private void fail(TemplateAdoption adoption, String error) {
        adoption.setStatus(AdoptionStatus.FAILED);
        adoption.setError(error);
        adoption.setFinishedAt(Instant.now(clock));
        adoptionMapper.updateById(adoption);
    }

    /**
     * 这个范围内还没加入过的核心题（主问、追问），技能按图谱里的顺序，技能内按文件里的顺序。
     * 深挖题不在里面（决策 061 第 1 节）；必会清单不包括用户不考虑的技能（决策 049 第 10 节）。
     */
    private List<Template> notAdopted(long userId, String skill) {
        List<Skill> skills;
        if (skill != null) {
            skills = List.of(skillService.find(skill).orElseThrow());
        } else {
            Set<String> ignored = settingsService.ignoredSkills(userId);
            skills = skillService.graph().skills().stream()
                    .filter(s -> s.tier() == Tier.REQUIRED && !ignored.contains(s.slug()))
                    .toList();
        }
        Set<String> adopted = adoptedSlugs(userId);
        return skills.stream()
                .flatMap(s -> skillService.templates(s.slug()).stream())
                .filter(t -> t.depth().core() && !adopted.contains(t.slug()))
                .toList();
    }

    /** 用户加入过的官方题：有没删除的知识点带着它的 slug */
    private Set<String> adoptedSlugs(long userId) {
        return knowledgePointMapper.selectList(new LambdaQueryWrapper<KnowledgePoint>()
                        .select(KnowledgePoint::getTemplateSlug)
                        .eq(KnowledgePoint::getUserId, userId)
                        .isNull(KnowledgePoint::getDeletedAt)
                        .isNotNull(KnowledgePoint::getTemplateSlug))
                .stream().map(KnowledgePoint::getTemplateSlug).collect(Collectors.toSet());
    }

    /**
     * 可以关联官方题的知识点：没删除、没关联过、参与调度。暂停和已会的也算，用户确实有这道题；
     * 只收录的（系统设计、个人经历）不算：它们不进每日计划，关联上之后这道核心题就永远学不到了。
     */
    private static LambdaQueryWrapper<KnowledgePoint> linkable(long userId) {
        return new LambdaQueryWrapper<KnowledgePoint>()
                .eq(KnowledgePoint::getUserId, userId)
                .isNull(KnowledgePoint::getDeletedAt)
                .isNull(KnowledgePoint::getTemplateSlug)
                .in(KnowledgePoint::getType, KnowledgePointType.scheduledTypes());
    }

    /**
     * 定下每一道怎么处理：用户改过的按用户的，其余的按默认。
     *
     * @throws BusinessException 改了不在结果里的官方题、没有接近的题却要关联、两道官方题关联到同一个知识点时为 BAD_REQUEST
     */
    private static List<Item> decide(List<Item> items, Map<String, AdoptionDecision> changes) {
        Set<String> unknown = new TreeSet<>(changes.keySet());
        items.forEach(item -> unknown.remove(item.template()));
        if (!unknown.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "这次加入里没有这些官方题：" + unknown);
        }
        List<Item> decided = items.stream()
                .map(item -> {
                    AdoptionDecision change = changes.get(item.template());
                    return item.decided(change != null ? change
                            : item.same() ? AdoptionDecision.LINKED : AdoptionDecision.ADDED);
                })
                .toList();
        Set<Long> linked = new HashSet<>();
        for (Item item : decided) {
            if (item.decision() != AdoptionDecision.LINKED) {
                continue;
            }
            if (item.kpId() == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "没有可以关联的知识点：" + item.template());
            }
            if (!linked.add(item.kpId())) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "一个知识点只能对应一道官方题：" + item.template());
            }
        }
        return decided;
    }

    /**
     * 检查判断结果是不是还符合现在的情况，跳过的不用检查。
     *
     * @return 要加入的官方题，按 slug
     * @throws BusinessException 有任何一道对不上时为 CONFLICT
     */
    private Map<String, Template> requireFresh(long userId, List<Item> decided) {
        List<Item> accepted = decided.stream().filter(item -> item.decision() != AdoptionDecision.SKIPPED).toList();
        Set<String> adopted = adoptedSlugs(userId);
        Map<Long, KnowledgePoint> linkable = byId(accepted.stream()
                .filter(item -> item.decision() == AdoptionDecision.LINKED).map(Item::kpId).toList(), linkable(userId));
        Map<String, Template> templates = new LinkedHashMap<>();
        for (Item item : accepted) {
            Template template = skillService.findTemplate(item.template()).orElse(null);
            boolean fresh = template != null && template.version() == item.version()
                    && !adopted.contains(template.slug());
            if (fresh && item.decision() == AdoptionDecision.LINKED) {
                KnowledgePoint kp = linkable.get(item.kpId());
                fresh = kp != null && template.skill().equals(kp.getSkillSlug());
            }
            if (!fresh) {
                throw new BusinessException(ErrorCode.CONFLICT, STALE);
            }
            templates.put(template.slug(), template);
        }
        return templates;
    }

    /** 把官方题原样复制成用户的知识点，排在待学最前面，彼此的先后不变 */
    private void copy(long userId, List<Template> templates) {
        List<Long> kpIds = knowledgePointService.create(userId, null, templates.stream()
                .map(t -> new NewKnowledgePoint(KnowledgePointType.valueOf(t.type()), t.title(), t.summary(), null))
                .toList());
        for (int i = 0; i < kpIds.size(); i++) {
            assign(userId, kpIds.get(i), templates.get(i));
        }
        knowledgePointService.moveToFront(userId, kpIds);
    }

    /** 在知识点上记它对应的官方题，技能和主题跟着官方题（决策 056 第 2 节） */
    private void assign(long userId, long kpId, Template template) {
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getTemplateSlug, template.slug())
                .set(KnowledgePoint::getTemplateVersion, template.version())
                .set(KnowledgePoint::getSkillSlug, template.skill())
                .set(KnowledgePoint::getSkillSource, SkillSource.TEMPLATE)
                .set(KnowledgePoint::getTopicSlug, template.topic())
                .set(KnowledgePoint::getTopicSource, TopicSource.TEMPLATE)
                .eq(KnowledgePoint::getId, kpId)
                .eq(KnowledgePoint::getUserId, userId));
    }

    private TemplateAdoptionView toView(TemplateAdoption adoption) {
        // 判断之后撤下的官方题不显示，确认时会提示结果过时
        List<Item> items = items(adoption).stream()
                .filter(item -> skillService.findTemplate(item.template()).isPresent())
                .toList();
        // 判断之后删掉的知识点也查得到（软删除），照样显示，确认时再提示结果过时
        Map<Long, KnowledgePoint> existing = byId(items.stream().map(Item::kpId).filter(Objects::nonNull).toList(),
                new LambdaQueryWrapper<KnowledgePoint>().eq(KnowledgePoint::getUserId, adoption.getUserId()));
        return new TemplateAdoptionView(adoption.getId(), adoption.getSkillSlug(), adoption.getStatus(),
                adoption.getError(),
                items.stream().filter(Item::same).map(item -> toItem(item, existing)).toList(),
                items.stream().filter(item -> !item.same()).map(item -> toItem(item, existing)).toList(),
                adoption.getCreatedAt(), adoption.getConfirmedAt());
    }

    private AdoptionItem toItem(Item item, Map<Long, KnowledgePoint> existing) {
        KnowledgePoint kp = item.kpId() == null ? null : existing.get(item.kpId());
        return new AdoptionItem(skillService.findTemplate(item.template()).orElseThrow(),
                kp == null ? null : new AdoptionItem.Existing(kp.getId(), kp.getTitle(), kp.getSummary()),
                item.missing(), item.decision());
    }

    private Map<Long, KnowledgePoint> byId(Collection<Long> kpIds, LambdaQueryWrapper<KnowledgePoint> query) {
        if (kpIds.isEmpty()) {
            return Map.of();
        }
        return knowledgePointMapper.selectList(query.in(KnowledgePoint::getId, kpIds)).stream()
                .collect(Collectors.toMap(KnowledgePoint::getId, Function.identity()));
    }

    private List<Item> items(TemplateAdoption adoption) {
        return adoption.getItems() == null ? List.of()
                : List.of(jsonMapper.readValue(adoption.getItems(), Item[].class));
    }

    private TemplateAdoption owned(long userId, long id) {
        TemplateAdoption adoption = adoptionMapper.selectById(id);
        if (adoption == null || adoption.getUserId() != userId) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "没有这次加入");
        }
        return adoption;
    }

    /**
     * 锁住这个用户的全部加入记录，让确认依次执行。只锁正在确认的那一行不够：
     * 同时确认“Redis”和“必会清单”时，两边都会看到还没加入，同一道官方题就复制了两份。
     */
    private void lockAll(long userId) {
        adoptionMapper.selectList(new LambdaQueryWrapper<TemplateAdoption>()
                .select(TemplateAdoption::getId)
                .eq(TemplateAdoption::getUserId, userId)
                .last("FOR UPDATE"));
    }

    private static LambdaQueryWrapper<TemplateAdoption> scope(long userId, String skill) {
        return new LambdaQueryWrapper<TemplateAdoption>()
                .eq(TemplateAdoption::getUserId, userId)
                .isNull(skill == null, TemplateAdoption::getSkillSlug)
                .eq(skill != null, TemplateAdoption::getSkillSlug, skill);
    }
}
