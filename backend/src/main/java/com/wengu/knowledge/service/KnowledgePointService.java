package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.common.exception.BusinessException;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.CodeEvidence;
import com.wengu.knowledge.dto.CodeFile;
import com.wengu.knowledge.dto.CodeMaterial;
import com.wengu.knowledge.dto.CodePrerequisite;
import com.wengu.knowledge.dto.KnowledgePointSummary;
import com.wengu.knowledge.dto.KnowledgePointType;
import com.wengu.knowledge.dto.SkillPriority;
import com.wengu.knowledge.dto.StudyMaterial;
import com.wengu.knowledge.dto.UpdateKnowledgePointRequest;
import com.wengu.knowledge.entity.ExtractionDraft;
import com.wengu.knowledge.entity.ExtractionDraftItem;
import com.wengu.knowledge.entity.KnowledgePoint;
import com.wengu.knowledge.entity.KnowledgePointStatus;
import com.wengu.knowledge.entity.KpCode;
import com.wengu.knowledge.entity.KpRevision;
import com.wengu.knowledge.entity.KpSource;
import com.wengu.knowledge.entity.SkillSource;
import com.wengu.knowledge.entity.TopicSource;
import com.wengu.knowledge.mapper.ExtractionDraftItemMapper;
import com.wengu.knowledge.mapper.ExtractionDraftMapper;
import com.wengu.knowledge.mapper.KnowledgePointMapper;
import com.wengu.knowledge.mapper.KpCodeMapper;
import com.wengu.knowledge.mapper.KpRevisionMapper;
import com.wengu.knowledge.mapper.KpSourceMapper;
import com.wengu.review.service.ReviewService;
import com.wengu.skill.dto.Skill;
import com.wengu.skill.service.SkillService;
import com.wengu.source.dto.CodeFileContent;
import com.wengu.source.dto.SourceQuestion;
import com.wengu.source.service.SourceService;
import com.wengu.user.service.UserSettingsService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.HashMap;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 知识点：创建、关联材料，以及抽取去重、每日计划、学习对话要用的查询；知识库中的编辑、暂停、删除、合并（#25）。
 * <p>
 * 软删除（决策 029）：已删除的知识点（deleted_at 不为空，被合并的也是）在这里的查询中一律显式排除，
 * 不用 MyBatis-Plus 的逻辑删除注解：撤销删除时要读出已删除的行，注解会挡住。
 */
@Service
public class KnowledgePointService {

    /** 标题最长 500 字，和 knowledge_point.title 的列宽一致 */
    private static final int MAX_TITLE_LENGTH = 500;

    private final KnowledgePointMapper knowledgePointMapper;
    private final KpSourceMapper kpSourceMapper;
    private final KpRevisionMapper revisionMapper;
    private final ExtractionDraftItemMapper draftItemMapper;
    private final ExtractionDraftMapper draftMapper;
    private final ReviewService reviewService;
    private final SourceService sourceService;
    private final Clock clock;
    private final KpCodeMapper kpCodeMapper;
    private final JsonMapper jsonMapper;
    private final SkillService skillService;
    private final SkillClassificationService skillClassificationService;
    private final UserSettingsService settingsService;

    public KnowledgePointService(KnowledgePointMapper knowledgePointMapper, KpSourceMapper kpSourceMapper,
                                 KpRevisionMapper revisionMapper, ExtractionDraftItemMapper draftItemMapper, ExtractionDraftMapper draftMapper,
                                 ReviewService reviewService, SourceService sourceService, Clock clock,
                                 KpCodeMapper kpCodeMapper, JsonMapper jsonMapper, SkillService skillService,
                                 SkillClassificationService skillClassificationService,
                                 UserSettingsService settingsService) {
        this.knowledgePointMapper = knowledgePointMapper;
        this.kpSourceMapper = kpSourceMapper;
        this.revisionMapper = revisionMapper;
        this.draftItemMapper = draftItemMapper;
        this.draftMapper = draftMapper;
        this.reviewService = reviewService;
        this.sourceService = sourceService;
        this.clock = clock;
        this.kpCodeMapper = kpCodeMapper;
        this.jsonMapper = jsonMapper;
        this.skillService = skillService;
        this.skillClassificationService = skillClassificationService;
        this.settingsService = settingsService;
    }

    /**
     * 一个待创建的知识点。
     *
     * @param draftItemId 来自哪个草稿条目；不是从草稿来的为 null
     * @param hasCode     是否带源码数据（确认源码草稿时为 true），决定个人经历题是否参与调度（决策 051）
     */
    public record NewKnowledgePoint(KnowledgePointType type, String title, String summary, Long draftItemId,
                                    boolean hasCode) {

        /** 不带源码的知识点 */
        public NewKnowledgePoint(KnowledgePointType type, String title, String summary, Long draftItemId) {
            this(type, title, summary, draftItemId, false);
        }
    }

    /**
     * 用户所有知识点的 id 和标题，按学习顺序排列，作为抽取的去重上下文（决策 014）。
     * 暂停的知识点也算：暂停只是暂时不学，知识点还在，再抽一个重复的没有意义。删除的不算。
     * <p>
     * userId 由调用方传入：抽取在后台线程中执行，读不到 CurrentUser（决策 013）。
     */
    public List<DedupContext.Existing> listTitles(long userId) {
        return knowledgePointMapper.selectList(new LambdaQueryWrapper<KnowledgePoint>()
                        .select(KnowledgePoint::getId, KnowledgePoint::getTitle)
                        .eq(KnowledgePoint::getUserId, userId)
                        .isNull(KnowledgePoint::getDeletedAt)
                        .orderByAsc(KnowledgePoint::getSortOrder)
                        .orderByAsc(KnowledgePoint::getId))
                .stream()
                .map(kp -> new DedupContext.Existing(kp.getId(), kp.getTitle()))
                .toList();
    }

    /**
     * 按给定顺序创建知识点（决策 015）：
     * <ul>
     *   <li>sort_order 接在用户已有知识点的最大值之后，连续编号，新知识就按这个顺序派发（决策 009）</li>
     *   <li>每个知识点关联到 sourceId（为 null 时不关联，例如以后由学习会话产生的知识点）</li>
     *   <li>参与调度的调用 review 初始化 card_state：SYSTEM_DESIGN 和不带源码的 EXPERIENCE 不初始化（决策 007、051）</li>
     * </ul>
     * 在调用方的事务中执行，任何一步失败都整体回滚。
     *
     * @return 新知识点的 id，和 points 的顺序一一对应
     */
    @Transactional
    public List<Long> create(long userId, Long sourceId, List<NewKnowledgePoint> points) {
        int sortOrder = maxSortOrder(userId);
        Instant now = Instant.now(clock);
        List<Long> ids = new ArrayList<>();
        List<Long> scheduled = new ArrayList<>();
        for (NewKnowledgePoint p : points) {
            KnowledgePoint kp = new KnowledgePoint();
            kp.setUserId(userId);
            kp.setType(p.type());
            kp.setTitle(p.title());
            kp.setSummary(p.summary());
            kp.setStatus(KnowledgePointStatus.ACTIVE);
            kp.setSortOrder(++sortOrder);
            kp.setDraftItemId(p.draftItemId());
            kp.setCreatedAt(now);
            kp.setUpdatedAt(now);
            knowledgePointMapper.insert(kp);
            ids.add(kp.getId());
            if (p.type().isScheduled(p.hasCode())) {
                scheduled.add(kp.getId());
            }
            if (sourceId != null) {
                kpSourceMapper.insert(KpSource.of(kp.getId(), sourceId, userId));
            }
        }
        if (!scheduled.isEmpty()) {
            reviewService.initCards(userId, scheduled);
        }
        return ids;
    }

    /**
     * 把知识点挪到学习顺序的最前面，彼此的先后不变（#31，决策 053）：学习缺口生成的知识点要在原知识点下次复习之前学到。
     * 新的 sort_order 比用户现有的最小值还小，可以是负数；每日计划和知识库都只按大小排，不受影响。
     * 删除的也参与求最小值，理由同 {@link #maxSortOrder}。
     * <p>
     * 在调用方的事务中执行（确认草稿时和生成知识点一起提交）。
     *
     * @param kpIds 按想要的先后排列；不属于该用户的 id 不会被改
     */
    @Transactional
    public void moveToFront(long userId, List<Long> kpIds) {
        if (kpIds.isEmpty()) {
            return;
        }
        int first = minSortOrder(userId) - kpIds.size();
        for (int i = 0; i < kpIds.size(); i++) {
            knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                    .eq(KnowledgePoint::getId, kpIds.get(i))
                    .eq(KnowledgePoint::getUserId, userId)
                    .set(KnowledgePoint::getSortOrder, first + i));
        }
    }

    /**
     * 给已有知识点补上与材料的关联，例如新资料中的题被已有知识点覆盖时（决策 014）。
     * 已经关联过的跳过；不属于该用户、已经不存在或已删除的知识点跳过。
     */
    @Transactional
    public void linkToSource(long userId, long sourceId, Collection<Long> kpIds) {
        if (kpIds.isEmpty()) {
            return;
        }
        Set<Long> owned = knowledgePointMapper.selectList(new LambdaQueryWrapper<KnowledgePoint>()
                        .select(KnowledgePoint::getId)
                        .eq(KnowledgePoint::getUserId, userId)
                        .isNull(KnowledgePoint::getDeletedAt)
                        .in(KnowledgePoint::getId, kpIds))
                .stream().map(KnowledgePoint::getId).collect(Collectors.toSet());
        if (owned.isEmpty()) {
            return;
        }
        Set<Long> linked = kpSourceMapper.selectList(new LambdaQueryWrapper<KpSource>()
                        .eq(KpSource::getSourceId, sourceId)
                        .in(KpSource::getKpId, owned))
                .stream().map(KpSource::getKpId).collect(Collectors.toSet());
        for (Long kpId : owned) {
            if (!linked.contains(kpId)) {
                kpSourceMapper.insert(KpSource.of(kpId, sourceId, userId));
            }
        }
    }

    /**
     * 每日计划第 6 步：从给定的 id 中去掉暂停的、删除的、只收录类型的，按学习顺序（sort_order、id）排列（决策 002 第 6 条）。
     * 只收录的类型本来没有调度状态；从别的类型改过来的保留了调度状态，在这里排除（决策 029）。
     * 候选 id 来自 review，这里只读 knowledge 自己的表；不属于该用户的 id 直接忽略。
     * <p>
     * 用 IN 查询、在数据库中排序，MVP 只有几百个知识点，足够快；到几千个以后再改。
     */
    public List<KnowledgePointSummary> activeInOrder(long userId, Collection<Long> kpIds) {
        if (kpIds.isEmpty()) {
            return List.of();
        }
        return knowledgePointMapper.selectList(new LambdaQueryWrapper<KnowledgePoint>()
                        .select(KnowledgePoint::getId, KnowledgePoint::getTitle, KnowledgePoint::getType)
                        .eq(KnowledgePoint::getUserId, userId)
                        .eq(KnowledgePoint::getStatus, KnowledgePointStatus.ACTIVE)
                        .isNull(KnowledgePoint::getDeletedAt)
                        .and(KnowledgePointService::scheduledOnly)
                        .in(KnowledgePoint::getId, kpIds)
                        .orderByAsc(KnowledgePoint::getSortOrder)
                        .orderByAsc(KnowledgePoint::getId))
                .stream()
                .map(kp -> new KnowledgePointSummary(kp.getId(), kp.getTitle(), kp.getType()))
                .toList();
    }

    /**
     * 每个知识点按主技能排在新学的哪一档（#147，决策 062）。只给出档位，怎么用它排由 plan 决定。
     * <p>
     * id 来自 {@link #activeInOrder}，这里不再排除删除的：两次查询之间刚好删掉的也要有结果，否则 plan 排序时会缺一个。
     */
    public Map<Long, SkillPriority> skillPriorities(long userId, Collection<Long> kpIds) {
        if (kpIds.isEmpty()) {
            return Map.of();
        }
        Set<String> ignored = settingsService.ignoredSkills(userId);
        return knowledgePointMapper.selectList(new LambdaQueryWrapper<KnowledgePoint>()
                        .select(KnowledgePoint::getId, KnowledgePoint::getSkillSlug)
                        .eq(KnowledgePoint::getUserId, userId)
                        .in(KnowledgePoint::getId, kpIds))
                .stream()
                .collect(Collectors.toMap(KnowledgePoint::getId, kp -> skillPriority(kp.getSkillSlug(), ignored)));
    }

    private SkillPriority skillPriority(String skillSlug, Set<String> ignored) {
        return skillService.find(skillSlug)
                .map(skill -> ignored.contains(skill.slug()) ? SkillPriority.IGNORED : SkillPriority.of(skill.tier()))
                .orElse(SkillPriority.OTHER);
    }

    /**
     * 知识点的标题，已删除、已合并的也返回：学习记录还在（决策 029），回顾当时的学习时要显示（#82）。
     * 不存在或不属于该用户时为 null。
     */
    public String titleIncludingDeleted(long userId, long kpId) {
        KnowledgePoint kp = knowledgePointMapper.selectById(kpId);
        return kp == null || kp.getUserId() != userId ? null : kp.getTitle();
    }

    /**
     * 按 id 查标题和类型，供每日计划显示今天已完成的条目（#48）。
     * 暂停的也返回：“今天学过”是已经发生的事，暂停不改变它；删除的不返回，知识点没了，今天页也不再显示。
     * 不属于该用户的 id 不在结果中。
     */
    public Map<Long, KnowledgePointSummary> summaries(long userId, Collection<Long> kpIds) {
        if (kpIds.isEmpty()) {
            return Map.of();
        }
        return knowledgePointMapper.selectList(new LambdaQueryWrapper<KnowledgePoint>()
                        .select(KnowledgePoint::getId, KnowledgePoint::getTitle, KnowledgePoint::getType)
                        .eq(KnowledgePoint::getUserId, userId)
                        .isNull(KnowledgePoint::getDeletedAt)
                        .in(KnowledgePoint::getId, kpIds))
                .stream()
                .collect(Collectors.toMap(KnowledgePoint::getId,
                        kp -> new KnowledgePointSummary(kp.getId(), kp.getTitle(), kp.getType())));
    }

    /**
     * 学习一个知识点时发给模型的材料：标题、类型、要点、来源面试题（#19）；源码知识点另外带上细节和依据的文件（#90）。
     * 来源面试题按“知识点 → 草稿条目 → 草稿的材料”找到，题号来自条目的 source_question_ids。
     * 暂停的知识点也能取：用户从知识库直接打开时照样可以学。
     *
     * @throws BusinessException 知识点不存在、不属于这个用户或已删除时为 NOT_FOUND
     */
    public StudyMaterial studyMaterial(long userId, long kpId) {
        KnowledgePoint kp = owned(userId, kpId);
        return new StudyMaterial(kp.getId(), kp.getTitle(), kp.getType(), kp.getSummary(),
                sourceQuestions(userId, kp.getDraftItemId()), codeMaterial(userId, kpId));
    }

    /**
     * 源码知识点的前置概念（#90），学习页在第一次学习前显示。只读 kp_code，不读源码文件：会话接口每次刷新都要调用。
     * 不是源码知识点、不属于这个用户时为空列表。
     */
    public List<CodePrerequisite> prerequisites(long userId, long kpId) {
        KpCode code = kpCodeMapper.selectById(kpId);
        if (code == null || code.getUserId() != userId) {
            return List.of();
        }
        return List.of(jsonMapper.readValue(code.getPrerequisites(), CodePrerequisite[].class));
    }

    /**
     * 源码知识点（#90）的细节、代码证明不了的问题、前置概念，以及代码依据涉及的文件。
     * 文件从导入时的快照（source_file）中取，按依据中第一次出现的顺序；不是源码知识点时为 null。
     */
    private CodeMaterial codeMaterial(long userId, long kpId) {
        KpCode code = kpCodeMapper.selectById(kpId);
        if (code == null || code.getUserId() != userId) {
            return null;
        }
        List<String> paths = Arrays.stream(jsonMapper.readValue(code.getEvidence(), CodeEvidence[].class))
                .map(CodeEvidence::file)
                .distinct()
                .toList();
        Map<String, String> contents = sourceService.getCodeFiles(userId, code.getSourceId(), paths).stream()
                .collect(Collectors.toMap(CodeFileContent::path, CodeFileContent::content));
        List<CodeFile> files = paths.stream()
                .filter(contents::containsKey)
                .map(path -> new CodeFile(path, contents.get(path)))
                .toList();
        return new CodeMaterial(code.getDetails(),
                List.of(jsonMapper.readValue(code.getUnverifiable(), String[].class)),
                List.of(jsonMapper.readValue(code.getPrerequisites(), CodePrerequisite[].class)), files);
    }

    /** 草稿条目引用的来源题，带上追问；找不到时返回空列表，不影响学习。 */
    private List<String> sourceQuestions(long userId, Long draftItemId) {
        ExtractionDraftItem item = draftItemId == null ? null : draftItemMapper.selectById(draftItemId);
        ExtractionDraft draft = item == null ? null : draftMapper.selectById(item.getDraftId());
        if (draft == null || draft.getSourceId() == null) {
            return List.of();
        }
        List<SourceQuestion> questions;
        try {
            questions = sourceService.getQuestions(userId, draft.getSourceId());
        } catch (BusinessException e) {
            // 材料被删掉了，或者没有题目
            return List.of();
        }
        Set<Integer> ids = Arrays.stream(item.getSourceQuestionIds().split(","))
                .map(String::strip)
                .map(Integer::valueOf)
                .collect(Collectors.toSet());
        return questions.stream()
                .filter(q -> ids.contains(q.id()))
                .map(q -> q.followUps().isEmpty() ? q.text()
                        : q.text() + "（追问：" + String.join("；", q.followUps()) + "）")
                .toList();
    }

    /**
     * 编辑标题、类型、要点（#25）、主技能（#140）和主题（#157），只改传了的字段。
     * 内容（标题、类型、要点）确实有改动时，先把修改前的内容存一份快照（kp_revision），再更新。
     * <p>
     * 改类型时的调度状态（决策 029）：
     * <ul>
     *   <li>改成参与调度的类型：还没有调度状态的初始化成新卡，已经有的接着用</li>
     *   <li>改成只收录的类型：调度状态保留，每日计划按类型排除（{@link #activeInOrder}）；改回来时进度还在</li>
     * </ul>
     * 主技能（决策 049 第 5 节、决策 057）：和现在不同时才算改，改后来源记为 USER，以后重新分类不会覆盖。
     * 前端整份提交表单，没动过的技能和现在相同，不会把 AI 分的变成 USER。技能不是内容，不留修改记录。
     * <p>
     * 主题（决策 056、058）同理，要属于改后的主技能。改了技能时：
     * <ul>
     *   <li>同时传了主题：主题来源记为 USER</li>
     *   <li>没传主题：原来的主题属于旧技能，清空；新技能是官方技能的，事务提交后在后台重新选</li>
     * </ul>
     *
     * @throws BusinessException 知识点不存在、不属于这个用户或已删除时为 NOT_FOUND；
     *                           标题或要点为空、标题过长、技能不存在、主题不属于改后的技能时为 BAD_REQUEST
     */
    @Transactional
    public void update(long userId, long kpId, UpdateKnowledgePointRequest request) {
        KnowledgePoint kp = owned(userId, kpId);
        String title = request.title() == null ? kp.getTitle() : validTitle(request.title());
        KnowledgePointType type = request.type() == null ? kp.getType() : request.type();
        String summary = request.summary() == null ? kp.getSummary() : validSummary(request.summary());
        if (request.skill() != null && !SkillValue.isAssignable(request.skill(), skillService)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "没有这个技能：" + request.skill());
        }
        boolean contentChanged = !title.equals(kp.getTitle()) || type != kp.getType() || !summary.equals(kp.getSummary());
        boolean skillChanged = request.skill() != null && !request.skill().equals(SkillValue.of(kp, skillService));
        // 改后的主技能对应的官方技能；项目经历、其他、还没分的没有主题
        Optional<Skill> skill = skillChanged ? skillService.find(request.skill()) : TopicValue.skillOf(kp, skillService);
        if (request.topic() != null && skill.filter(s -> TopicValue.isAssignable(request.topic(), s)).isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "这个技能下没有这个主题：" + request.topic());
        }
        boolean topicChanged = request.topic() != null
                && (skillChanged || !request.topic().equals(TopicValue.of(kp, skillService)));
        if (!contentChanged && !skillChanged && !topicChanged) {
            // 没有改动不留记录，前端可以放心地整份提交
            return;
        }
        Instant now = Instant.now(clock);
        LambdaUpdateWrapper<KnowledgePoint> update = new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getUpdatedAt, now)
                .eq(KnowledgePoint::getId, kpId);
        if (contentChanged) {
            revisionMapper.insert(KpRevision.before(kp, now));
            if (type != kp.getType() && type.isScheduled(kpCodeMapper.selectById(kpId) != null)) {
                reviewService.ensureCard(userId, kpId);
            }
            update.set(KnowledgePoint::getTitle, title)
                    .set(KnowledgePoint::getType, type)
                    .set(KnowledgePoint::getSummary, summary);
        }
        if (skillChanged) {
            update.set(KnowledgePoint::getSkillSlug, SkillValue.toSlug(request.skill()))
                    .set(KnowledgePoint::getSkillSource, SkillSource.USER);
        }
        if (topicChanged) {
            update.set(KnowledgePoint::getTopicSlug, TopicValue.toSlug(request.topic()))
                    .set(KnowledgePoint::getTopicSource, TopicSource.USER);
        } else if (skillChanged) {
            update.set(KnowledgePoint::getTopicSlug, null)
                    .set(KnowledgePoint::getTopicSource, null);
        }
        knowledgePointMapper.update(update);
        if (skillChanged && !topicChanged && skill.isPresent()) {
            skillClassificationService.onSkillChanged(userId);
        }
    }

    private static String validTitle(String title) {
        String stripped = title.strip();
        if (stripped.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "标题不能为空");
        }
        if (stripped.length() > MAX_TITLE_LENGTH) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "标题最长 " + MAX_TITLE_LENGTH + " 字");
        }
        return stripped;
    }

    private static String validSummary(String summary) {
        String stripped = summary.strip();
        if (stripped.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "要点不能为空");
        }
        return stripped;
    }

    /**
     * 暂停复习（#25）：不再进每日计划，调度状态不动。已经暂停的照样成功。
     * 恢复后，暂停期间到期的会马上作为到期复习出现。
     *
     * @throws BusinessException 没有选择知识点时为 BAD_REQUEST；有任何一个不存在、不属于这个用户或已删除时为 NOT_FOUND，整批不执行
     */
    @Transactional
    public void suspend(long userId, Collection<Long> ids) {
        setStatus(userId, ids, KnowledgePointStatus.SUSPENDED);
    }

    /**
     * 标为已会（#150，决策 055）：不再进每日计划，调度状态和学习记录不动。已经是已会的照样成功，
     * 暂停的直接变成已会（两者互斥）。今天新学里的题标掉后，每日计划会用下一道待学补上名额。
     * 规则同 {@link #suspend}。
     */
    @Transactional
    public void markKnown(long userId, Collection<Long> ids) {
        setStatus(userId, ids, KnowledgePointStatus.KNOWN);
    }

    /** 恢复复习：暂停的和已会的都改回正常，规则同 {@link #suspend}。 */
    @Transactional
    public void resume(long userId, Collection<Long> ids) {
        setStatus(userId, ids, KnowledgePointStatus.ACTIVE);
    }

    private void setStatus(long userId, Collection<Long> ids, KnowledgePointStatus status) {
        Set<Long> selected = requireAll(userId, ids, false);
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getStatus, status)
                .set(KnowledgePoint::getUpdatedAt, Instant.now(clock))
                .in(KnowledgePoint::getId, selected));
    }

    /**
     * 删除（软删除，决策 029）：只写 deleted_at。status、调度状态、学习记录、来源都不动，撤销后原样回来。
     *
     * @throws BusinessException 规则同 {@link #suspend}
     */
    @Transactional
    public void delete(long userId, Collection<Long> ids) {
        Set<Long> selected = requireAll(userId, ids, false);
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getDeletedAt, Instant.now(clock))
                .in(KnowledgePoint::getId, selected));
    }

    /**
     * 撤销删除：清空 deleted_at。后端不限时间，前端只在删除后的几秒钟内提供入口。
     * 被合并的不能撤销：合并没有撤销，恢复出来会和主知识点重复。
     *
     * @throws BusinessException 没有选择知识点时为 BAD_REQUEST；有任何一个不存在、不属于这个用户、没有删除或是被合并的时为 NOT_FOUND
     */
    @Transactional
    public void restore(long userId, Collection<Long> ids) {
        Set<Long> selected = requireAll(userId, ids, true);
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getDeletedAt, null)
                .in(KnowledgePoint::getId, selected));
    }

    /**
     * 合并（决策 029）：主知识点的标题、要点、类型、排序、复习进度都不变；被合并的来源（kp_source）补关联到主知识点上，
     * 然后软删除，并在 merged_into 记下主知识点。
     * <ul>
     *   <li>被合并的学习记录（review_log、会话）和调度状态留在原知识点上，不搬：那是另一张卡自己的复习序列，
     *       搬过来会和主知识点的混在一起。#50 的详情通过 merged_into 把它们一起显示</li>
     *   <li>之前并进被合并者的，merged_into 改指向新的主知识点，被合并的始终指向一个还在的知识点</li>
     *   <li>被合并的对应着官方题、主知识点没有时，这个关联转给主知识点（#144）：否则下次加入官方题时，又会多出一道一样的</li>
     *   <li>合并没有撤销</li>
     * </ul>
     *
     * @throws BusinessException 没有选择主知识点或被合并的、被合并的包含主知识点时为 BAD_REQUEST；
     *                           任何一个不存在、不属于这个用户或已删除时为 NOT_FOUND，都不执行
     */
    @Transactional
    public void merge(long userId, Long primaryId, Collection<Long> mergedIds) {
        if (primaryId == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "没有选择主知识点");
        }
        KnowledgePoint primary = owned(userId, primaryId);
        Set<Long> merged = requireAll(userId, mergedIds, false);
        if (merged.contains(primaryId)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "主知识点不能同时被合并");
        }

        Set<Long> primarySources = kpSourceMapper.selectList(new LambdaQueryWrapper<KpSource>()
                        .eq(KpSource::getKpId, primaryId))
                .stream().map(KpSource::getSourceId).collect(Collectors.toSet());
        for (KpSource link : kpSourceMapper.selectList(new LambdaQueryWrapper<KpSource>()
                .in(KpSource::getKpId, merged))) {
            // 被合并的几个可能来自同一份材料，加进集合后不会重复关联
            if (primarySources.add(link.getSourceId())) {
                kpSourceMapper.insert(KpSource.of(primaryId, link.getSourceId(), userId));
            }
        }

        if (primary.getTemplateSlug() == null) {
            inheritTemplate(primaryId, merged);
        }

        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getMergedInto, primaryId)
                .eq(KnowledgePoint::getUserId, userId)
                .in(KnowledgePoint::getMergedInto, merged));
        knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                .set(KnowledgePoint::getDeletedAt, Instant.now(clock))
                .set(KnowledgePoint::getMergedInto, primaryId)
                .in(KnowledgePoint::getId, merged));
    }

    /** 被合并的里面有对应官方题的，把关联记到主知识点上；有几个时取学习顺序最前的，一个知识点只对应一道官方题 */
    private void inheritTemplate(long primaryId, Set<Long> merged) {
        KnowledgePoint linked = knowledgePointMapper.selectOne(new LambdaQueryWrapper<KnowledgePoint>()
                .select(KnowledgePoint::getTemplateSlug, KnowledgePoint::getTemplateVersion)
                .in(KnowledgePoint::getId, merged)
                .isNotNull(KnowledgePoint::getTemplateSlug)
                .orderByAsc(KnowledgePoint::getSortOrder)
                .orderByAsc(KnowledgePoint::getId)
                .last("LIMIT 1"));
        if (linked != null) {
            knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                    .set(KnowledgePoint::getTemplateSlug, linked.getTemplateSlug())
                    .set(KnowledgePoint::getTemplateVersion, linked.getTemplateVersion())
                    .eq(KnowledgePoint::getId, primaryId));
        }
    }

    /**
     * 批量操作的检查：ids 不能为空，而且每一个都属于这个用户、处于要求的删除状态，否则整批都不执行。
     *
     * @param deleted false 要求都没删除；true 要求都是删除的、且不是被合并的
     * @return 去重后的 id
     */
    private Set<Long> requireAll(long userId, Collection<Long> ids, boolean deleted) {
        if (ids == null || ids.isEmpty() || ids.stream().anyMatch(Objects::isNull)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "没有选择知识点");
        }
        Set<Long> selected = Set.copyOf(ids);
        LambdaQueryWrapper<KnowledgePoint> query = new LambdaQueryWrapper<KnowledgePoint>()
                .eq(KnowledgePoint::getUserId, userId)
                .in(KnowledgePoint::getId, selected);
        if (deleted) {
            query.isNotNull(KnowledgePoint::getDeletedAt).isNull(KnowledgePoint::getMergedInto);
        } else {
            query.isNull(KnowledgePoint::getDeletedAt);
        }
        if (knowledgePointMapper.selectCount(query) != selected.size()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "知识点不存在");
        }
        return selected;
    }

    /** 属于这个用户、没有删除的知识点；否则 NOT_FOUND，不区分是哪种情况，免得别人试探出 id */
    private KnowledgePoint owned(long userId, long kpId) {
        KnowledgePoint kp = knowledgePointMapper.selectById(kpId);
        if (kp == null || kp.getUserId() != userId || kp.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "知识点不存在");
        }
        return kp;
    }

    /** 用户的知识点总数，暂停的也算，删除的不算。今天页据此判断是否显示空状态（#49）。 */
    public int count(long userId) {
        return Math.toIntExact(knowledgePointMapper.selectCount(new LambdaQueryWrapper<KnowledgePoint>()
                .eq(KnowledgePoint::getUserId, userId)
                .isNull(KnowledgePoint::getDeletedAt)));
    }

    /**
     * 打乱待学的顺序（#77）：按“来源资料 + 题号”分组，只打乱组与组之间的顺序，同一道题拆出的知识点保持先后。
     * <p>
     * 只在待学知识点原来占用的 sort_order 之间重新分配，学过的、暂停的、只收录的一行都不动。
     * 待学的范围和知识库的“待学”一致。每日计划不用改，仍按 sort_order 派发。
     *
     * @return 打乱了多少个待学知识点
     */
    @Transactional
    public int shufflePending(long userId) {
        List<KnowledgePoint> pending = pendingInOrder(userId);
        Map<Long, QuestionKey> keys = questionKeys(userId, pending);
        // 找不到来源题的用知识点自己的 id 作 key，单独成组；Long 和 QuestionKey 不会相等
        List<KnowledgePoint> shuffled = PendingShuffle.shuffle(pending,
                kp -> keys.containsKey(kp.getId()) ? keys.get(kp.getId()) : kp.getId(), new Random());
        for (int i = 0; i < shuffled.size(); i++) {
            KnowledgePoint kp = shuffled.get(i);
            // pending 按 sort_order 排好，第 i 个的 sort_order 就是第 i 个位置
            Integer slot = pending.get(i).getSortOrder();
            if (!slot.equals(kp.getSortOrder())) {
                knowledgePointMapper.update(new LambdaUpdateWrapper<KnowledgePoint>()
                        .eq(KnowledgePoint::getId, kp.getId())
                        .set(KnowledgePoint::getSortOrder, slot));
            }
        }
        return pending.size();
    }

    /** 一道来源题：不同资料的题号会重复，要连资料一起比较 */
    private record QuestionKey(long sourceId, int questionId) {
    }

    /** 待学的知识点，按学习顺序：没学过、没暂停、没删除、参与调度 */
    private List<KnowledgePoint> pendingInOrder(long userId) {
        List<Long> newIds = reviewService.newKpIds(userId);
        if (newIds.isEmpty()) {
            return List.of();
        }
        return knowledgePointMapper.selectList(new LambdaQueryWrapper<KnowledgePoint>()
                .select(KnowledgePoint::getId, KnowledgePoint::getSortOrder, KnowledgePoint::getDraftItemId)
                .eq(KnowledgePoint::getUserId, userId)
                .eq(KnowledgePoint::getStatus, KnowledgePointStatus.ACTIVE)
                .isNull(KnowledgePoint::getDeletedAt)
                .and(KnowledgePointService::scheduledOnly)
                .in(KnowledgePoint::getId, newIds)
                .orderByAsc(KnowledgePoint::getSortOrder)
                .orderByAsc(KnowledgePoint::getId));
    }

    /**
     * 每个知识点属于哪道来源题：知识点 → 草稿条目 → 草稿的资料和题号。找不到的不在结果中。
     * 一个条目来自多道题时用最小的题号；合并过的知识点用主知识点自己的条目。
     */
    private Map<Long, QuestionKey> questionKeys(long userId, List<KnowledgePoint> pending) {
        List<Long> itemIds = pending.stream().map(KnowledgePoint::getDraftItemId).filter(Objects::nonNull).distinct().toList();
        if (itemIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, ExtractionDraftItem> items = draftItemMapper.selectList(new LambdaQueryWrapper<ExtractionDraftItem>()
                        .eq(ExtractionDraftItem::getUserId, userId)
                        .in(ExtractionDraftItem::getId, itemIds))
                .stream().collect(Collectors.toMap(ExtractionDraftItem::getId, item -> item));
        if (items.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> draftSources = draftMapper.selectList(new LambdaQueryWrapper<ExtractionDraft>()
                        .select(ExtractionDraft::getId, ExtractionDraft::getSourceId)
                        .in(ExtractionDraft::getId, items.values().stream().map(ExtractionDraftItem::getDraftId).distinct().toList()))
                .stream()
                .filter(draft -> draft.getSourceId() != null)
                .collect(Collectors.toMap(ExtractionDraft::getId, ExtractionDraft::getSourceId));

        Map<Long, QuestionKey> keys = new HashMap<>();
        for (KnowledgePoint kp : pending) {
            ExtractionDraftItem item = items.get(kp.getDraftItemId());
            Long sourceId = item == null ? null : draftSources.get(item.getDraftId());
            OptionalInt question = item == null ? OptionalInt.empty() : smallestQuestion(item.getSourceQuestionIds());
            if (sourceId != null && question.isPresent()) {
                keys.put(kp.getId(), new QuestionKey(sourceId, question.getAsInt()));
            }
        }
        return keys;
    }

    /** 逗号分隔的题号中最小的一个，如 "5,1,3" 是 1 */
    private static OptionalInt smallestQuestion(String questionIds) {
        if (questionIds == null || questionIds.isBlank()) {
            return OptionalInt.empty();
        }
        return Arrays.stream(questionIds.split(",")).map(String::trim).filter(id -> !id.isEmpty())
                .mapToInt(Integer::parseInt).min();
    }

    /**
     * 用户已有知识点中最大的 sort_order，没有知识点时为 0。
     * 删除的也算：否则新知识点会用上删除的那个的序号，撤销删除后两个排序相同。
     */
    private int maxSortOrder(long userId) {
        KnowledgePoint last = knowledgePointMapper.selectOne(new LambdaQueryWrapper<KnowledgePoint>()
                .select(KnowledgePoint::getSortOrder)
                .eq(KnowledgePoint::getUserId, userId)
                .orderByDesc(KnowledgePoint::getSortOrder)
                .last("LIMIT 1"));
        return last == null ? 0 : last.getSortOrder();
    }

    /** 用户已有知识点中最小的 sort_order，没有知识点时为 0。删除的也算 */
    private int minSortOrder(long userId) {
        KnowledgePoint first = knowledgePointMapper.selectOne(new LambdaQueryWrapper<KnowledgePoint>()
                .select(KnowledgePoint::getSortOrder)
                .eq(KnowledgePoint::getUserId, userId)
                .orderByAsc(KnowledgePoint::getSortOrder)
                .last("LIMIT 1"));
        return first == null ? 0 : first.getSortOrder();
    }

    /**
     * 只取参与调度的知识点（决策 051）：类型本身参与调度，或者是带源码（kp_code 中有这一行）的个人经历题。
     * 用法：{@code .and(KnowledgePointService::scheduledOnly)}，条件整体加括号，不会和外面的 AND 搅在一起
     */
    private static void scheduledOnly(LambdaQueryWrapper<KnowledgePoint> query) {
        query.in(KnowledgePoint::getType, KnowledgePointType.scheduledTypes())
                .or(code -> code.eq(KnowledgePoint::getType, KnowledgePointType.EXPERIENCE)
                        .inSql(KnowledgePoint::getId, "SELECT kp_id FROM kp_code"));
    }
}
