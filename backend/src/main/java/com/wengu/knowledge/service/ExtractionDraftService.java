package com.wengu.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.common.exception.BusinessException;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.BatchView;
import com.wengu.knowledge.dto.CodeEvidence;
import com.wengu.knowledge.dto.ConfirmDraftRequest;
import com.wengu.knowledge.dto.CoveredView;
import com.wengu.knowledge.dto.CreateDraftRequest;
import com.wengu.knowledge.dto.DraftExtractedEvent;
import com.wengu.knowledge.dto.DraftItemView;
import com.wengu.knowledge.dto.DraftSummary;
import com.wengu.knowledge.dto.DraftView;
import com.wengu.knowledge.dto.ExtractionQuestion;
import com.wengu.knowledge.dto.ResolvedCovered;
import com.wengu.knowledge.dto.UncoveredQuestion;
import com.wengu.knowledge.entity.BatchStatus;
import com.wengu.knowledge.entity.DraftStatus;
import com.wengu.knowledge.entity.ExtractionBatch;
import com.wengu.knowledge.entity.ExtractionDraft;
import com.wengu.knowledge.entity.ExtractionDraftItem;
import com.wengu.knowledge.entity.ExtractionDraftItemCode;
import com.wengu.knowledge.entity.ItemDecision;
import com.wengu.knowledge.entity.KpCode;
import com.wengu.knowledge.mapper.ExtractionBatchMapper;
import com.wengu.knowledge.mapper.ExtractionDraftItemCodeMapper;
import com.wengu.knowledge.mapper.ExtractionDraftItemMapper;
import com.wengu.knowledge.mapper.ExtractionDraftMapper;
import com.wengu.knowledge.mapper.KpCodeMapper;
import com.wengu.source.dto.SourceQuestion;
import com.wengu.source.entity.SourceType;
import com.wengu.source.service.SourceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 从导入的材料中抽取知识点，结果存成草稿，用户确认后生成知识点。表结构见决策 012，异步与分批见决策 013，
 * 确认见决策 015。
 * <p>
 * 这里只处理请求：建草稿和批次、查询、重试、确认。调用模型由 {@link ExtractionWorker} 在后台执行，
 * 前端轮询 {@link #get} 查看进度。
 */
@Service
public class ExtractionDraftService {

    private static final Logger log = LoggerFactory.getLogger(ExtractionDraftService.class);

    private final SourceService sourceService;
    private final ExtractionWorker worker;
    private final KnowledgePointService knowledgePointService;
    private final ExtractionDraftMapper draftMapper;
    private final ExtractionBatchMapper batchMapper;
    private final ExtractionDraftItemMapper itemMapper;
    private final ExtractionDraftItemCodeMapper itemCodeMapper;
    private final KpCodeMapper kpCodeMapper;
    private final Clock clock;
    private final JsonMapper jsonMapper;
    private final TransactionTemplate transactionTemplate;
    private final SkillClassificationService skillClassificationService;

    public ExtractionDraftService(SourceService sourceService, ExtractionWorker worker,
                                  KnowledgePointService knowledgePointService,
                                  ExtractionDraftMapper draftMapper, ExtractionBatchMapper batchMapper,
                                  ExtractionDraftItemMapper itemMapper, ExtractionDraftItemCodeMapper itemCodeMapper,
                                  KpCodeMapper kpCodeMapper, Clock clock,
                                  JsonMapper jsonMapper, TransactionTemplate transactionTemplate,
                                  SkillClassificationService skillClassificationService) {
        this.sourceService = sourceService;
        this.worker = worker;
        this.knowledgePointService = knowledgePointService;
        this.draftMapper = draftMapper;
        this.batchMapper = batchMapper;
        this.itemMapper = itemMapper;
        this.itemCodeMapper = itemCodeMapper;
        this.kpCodeMapper = kpCodeMapper;
        this.clock = clock;
        this.jsonMapper = jsonMapper;
        this.transactionTemplate = transactionTemplate;
        this.skillClassificationService = skillClassificationService;
    }

    /** 每批最多的题数。M0 的抽取实验和 prompt v5 都是按 30 题左右验证的（决策 005）。 */
    static final int BATCH_SIZE = 30;

    /**
     * 发起抽取：建草稿和排队中的批次，交给后台执行，立即返回 RUNNING 的草稿。
     * 超过 {@link #BATCH_SIZE} 题时分成几批，后台按批号顺序执行。
     * <p>
     * 事务提交之后才交给后台，否则后台线程可能读不到刚插入的批次。
     */
    public DraftView create(long userId, CreateDraftRequest request) {
        if (request.sourceId() == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少 sourceId");
        }
        List<List<ExtractionQuestion>> batches;
        if (sourceService.getType(userId, request.sourceId()) == SourceType.CODE) {
            // 源码（#90，决策 050）：15 万字符以内一次调用就够，只建一批；没有题目，输入是导入的全部文件，执行时再读
            if (request.questionIds() != null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "源码材料不按题目抽取，不要传 questionIds");
            }
            batches = List.of(List.of());
        } else {
            List<SourceQuestion> selected = select(sourceService.getQuestions(userId, request.sourceId()),
                    request.questionIds());
            batches = partition(selected.stream().map(ExtractionDraftService::toExtractionQuestion).toList(), BATCH_SIZE);
        }
        Instant now = Instant.now(clock);

        ExtractionDraft draft = new ExtractionDraft();
        draft.setUserId(userId);
        draft.setSourceId(request.sourceId());
        draft.setCreatedAt(now);
        transactionTemplate.executeWithoutResult(status -> {
            draftMapper.insert(draft);
            for (int i = 0; i < batches.size(); i++) {
                batchMapper.insert(newBatch(draft, i + 1, jsonMapper.writeValueAsString(batches.get(i)), now));
            }
        });
        worker.submit(draft.getId());
        return get(userId, draft.getId());
    }

    /**
     * 按原文顺序分成每批不超过 maxSize 题，各批题数尽量相等：31 题分成 16 + 15，而不是 30 + 1。
     * 保持原文顺序，是因为相邻的题通常属于同一主题，分在一批里模型才能合并。
     */
    static <T> List<List<T>> partition(List<T> items, int maxSize) {
        int count = (items.size() + maxSize - 1) / maxSize;
        List<List<T>> batches = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < count; i++) {
            // 前 items.size() % count 批各多分一题
            int size = items.size() / count + (i < items.size() % count ? 1 : 0);
            batches.add(items.subList(start, start + size));
            start += size;
        }
        return batches;
    }

    /** 查看草稿。不存在或不属于这个用户时为 NOT_FOUND。 */
    public DraftView get(long userId, long draftId) {
        ExtractionDraft draft = find(userId, draftId);
        List<ExtractionBatch> batches = latestBatches(draftId);
        return toView(draft, batches, orderedItems(batches));
    }

    /** 已确认的草稿最多返回几份，供导入页的“最近导入”。M1 不做分页。 */
    static final int CONFIRMED_LIMIT = 10;

    /**
     * 用户的草稿列表，新的在前：未确认的全部返回，已确认的只返回最近 {@link #CONFIRMED_LIMIT} 份。
     * 未确认的不限数量：只取最近几份的话，一份旧的“等你确认”会被挤出列表，今天页就再也看不到它（#48）。
     * <p>
     * 一共五次查询：未确认的草稿、已确认的草稿、这些草稿的全部批次（用来推算状态）、成功批次中的条目、材料名称。
     */
    public List<DraftSummary> list(long userId) {
        List<ExtractionDraft> drafts = new ArrayList<>(draftMapper.selectList(new LambdaQueryWrapper<ExtractionDraft>()
                .eq(ExtractionDraft::getUserId, userId)
                .isNull(ExtractionDraft::getConfirmedAt)));
        // 已确认的学习缺口草稿不返回（决策 053）：每天会有好几份，会把真正的导入挤出“最近 10 份”。
        // knowledge 不能查 source 的表，所以先问 source 要这些材料的 id，再在查询里排除
        Set<Long> gapSourceIds = sourceService.idsOfType(userId, SourceType.GAP);
        drafts.addAll(draftMapper.selectList(new LambdaQueryWrapper<ExtractionDraft>()
                .eq(ExtractionDraft::getUserId, userId)
                .isNotNull(ExtractionDraft::getConfirmedAt)
                .and(!gapSourceIds.isEmpty(), w -> w.isNull(ExtractionDraft::getSourceId)
                        .or().notIn(ExtractionDraft::getSourceId, gapSourceIds))
                .orderByDesc(ExtractionDraft::getId)
                .last("LIMIT " + CONFIRMED_LIMIT)));
        if (drafts.isEmpty()) {
            return List.of();
        }
        drafts.sort(Comparator.comparing(ExtractionDraft::getId).reversed());

        List<Long> draftIds = drafts.stream().map(ExtractionDraft::getId).toList();
        Map<Long, List<ExtractionBatch>> latestByDraft = batchMapper.selectList(
                        new LambdaQueryWrapper<ExtractionBatch>()
                                .in(ExtractionBatch::getDraftId, draftIds)
                                .orderByAsc(ExtractionBatch::getBatchNo)
                                .orderByAsc(ExtractionBatch::getId))
                .stream()
                .collect(Collectors.groupingBy(ExtractionBatch::getDraftId,
                        Collectors.collectingAndThen(Collectors.toList(), ExtractionDraftService::latestPerBatchNo)));
        Map<Long, Long> itemCounts = itemCountsOfReadyBatches(latestByDraft);
        Map<Long, String> sourceNames = sourceService.getNames(userId,
                drafts.stream().map(ExtractionDraft::getSourceId).collect(Collectors.toSet()));

        return drafts.stream().map(draft -> {
            List<ExtractionBatch> batches = latestByDraft.getOrDefault(draft.getId(), List.of());
            DraftStatus status = draft.getConfirmedAt() != null ? DraftStatus.CONFIRMED : statusOf(batches);
            int itemCount = batches.stream()
                    .mapToInt(b -> Math.toIntExact(itemCounts.getOrDefault(b.getId(), 0L)))
                    .sum();
            return new DraftSummary(draft.getId(), draft.getSourceId(), sourceNames.get(draft.getSourceId()),
                    status, itemCount, draft.getCreatedAt());
        }).toList();
    }

    /** 每个成功批次中的条目数，按批次 id 分组。和详情一样只算成功的批次（见 orderedItems）。 */
    private Map<Long, Long> itemCountsOfReadyBatches(Map<Long, List<ExtractionBatch>> latestByDraft) {
        List<Long> readyIds = latestByDraft.values().stream()
                .flatMap(List::stream)
                .filter(b -> b.getStatus() == BatchStatus.READY)
                .map(ExtractionBatch::getId)
                .toList();
        if (readyIds.isEmpty()) {
            return Map.of();
        }
        return itemMapper.selectList(new LambdaQueryWrapper<ExtractionDraftItem>()
                        .select(ExtractionDraftItem::getBatchId)
                        .in(ExtractionDraftItem::getBatchId, readyIds))
                .stream()
                .collect(Collectors.groupingBy(ExtractionDraftItem::getBatchId, Collectors.counting()));
    }

    /**
     * 重试失败的批次：每个失败的批次新增一行排队，旧行保留（失败数据留给 #9）。
     * <p>
     * 先锁住草稿这一行，两个同时到达的重试请求不会都插入新批次。
     *
     * @throws BusinessException 草稿还在抽取中时为 CONFLICT；没有失败的批次时为 BAD_REQUEST
     */
    public DraftView retry(long userId, long draftId) {
        ExtractionDraft draft = find(userId, draftId);
        Instant now = Instant.now(clock);
        transactionTemplate.executeWithoutResult(status -> {
            if (lock(draftId).getConfirmedAt() != null) {
                throw new BusinessException(ErrorCode.CONFLICT, "草稿已经确认，不能再重试");
            }
            List<ExtractionBatch> batches = latestBatches(draftId);
            if (statusOf(batches) == DraftStatus.RUNNING) {
                throw new BusinessException(ErrorCode.CONFLICT, "草稿正在抽取中，请等待完成");
            }
            List<ExtractionBatch> failed = batches.stream().filter(b -> b.getStatus() == BatchStatus.FAILED).toList();
            if (failed.isEmpty()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "没有需要重试的批次");
            }
            failed.forEach(b -> batchMapper.insert(newBatch(draft, b.getBatchNo(), b.getQuestions(), now)));
        });
        worker.submit(draftId);
        return get(userId, draftId);
    }

    /**
     * 确认草稿（决策 015）：勾选的条目按草稿中的顺序生成知识点，关联到这份材料，参与调度的类型初始化 card_state；
     * covered 中引用的已有知识点也关联到这份材料；源码条目的细节、代码依据等复制到 kp_code（#90）；
     * 每个条目记下 ACCEPTED 或 REJECTED。全部在一个事务中完成。
     * <p>
     * 只有所有批次都成功（READY）的草稿才能确认：有批次失败时先重试，否则失败批次中的题会悄悄地没有被抽取。
     * 全部取消勾选也可以确认，等于“这份草稿处理完了，一个都不要”。
     *
     * @throws BusinessException 已经确认过、或者还不是 READY 时为 CONFLICT；取消的条目不属于这份草稿时为 BAD_REQUEST
     */
    public DraftView confirm(long userId, long draftId, ConfirmDraftRequest request) {
        Set<Long> rejected = request == null || request.rejectedItemIds() == null ? Set.of()
                : new HashSet<>(request.rejectedItemIds());
        doConfirm(userId, draftId, rejected, false);
        return get(userId, draftId);
    }

    /**
     * 确认的主体，用户确认和学习缺口的自动确认共用。
     *
     * @param toFront 新知识点挪到学习顺序的最前面（学习缺口，决策 053）；否则接在已有知识点之后
     */
    private void doConfirm(long userId, long draftId, Set<Long> rejected, boolean toFront) {
        ExtractionDraft draft = find(userId, draftId);
        Instant now = Instant.now(clock);
        transactionTemplate.executeWithoutResult(status -> {
            if (lock(draftId).getConfirmedAt() != null) {
                throw new BusinessException(ErrorCode.CONFLICT, "草稿已经确认过");
            }
            List<ExtractionBatch> batches = latestBatches(draftId);
            if (statusOf(batches) != DraftStatus.READY) {
                throw new BusinessException(ErrorCode.CONFLICT, "草稿还没有全部抽取成功，有失败的批次请先重试");
            }
            List<ExtractionDraftItem> items = orderedItems(batches);
            Set<Long> unknown = new TreeSet<>(rejected);
            items.forEach(item -> unknown.remove(item.getId()));
            if (!unknown.isEmpty()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "条目不存在：" + unknown);
            }

            List<ExtractionDraftItem> accepted = items.stream().filter(item -> !rejected.contains(item.getId())).toList();
            // 先查出哪些条目带源码：带源码的个人经历题在生成时就初始化调度状态（决策 051）
            Map<Long, ExtractionDraftItemCode> codes = itemCodes(accepted);
            List<Long> kpIds = knowledgePointService.create(draft.getUserId(), draft.getSourceId(), accepted.stream()
                    .map(item -> new KnowledgePointService.NewKnowledgePoint(
                            item.getType(), item.getTitle(), item.getSummary(), item.getId(), codes.containsKey(item.getId())))
                    .toList());
            if (toFront) {
                knowledgePointService.moveToFront(draft.getUserId(), kpIds);
            }
            copyCode(accepted, kpIds, draft.getSourceId(), codes);
            if (draft.getSourceId() != null) {
                knowledgePointService.linkToSource(draft.getUserId(), draft.getSourceId(), coveredKnowledgePoints(batches));
            }
            markDecision(accepted.stream().map(ExtractionDraftItem::getId).toList(), ItemDecision.ACCEPTED);
            markDecision(List.copyOf(rejected), ItemDecision.REJECTED);
            draftMapper.update(new LambdaUpdateWrapper<ExtractionDraft>()
                    .eq(ExtractionDraft::getId, draftId)
                    .set(ExtractionDraft::getConfirmedAt, now));
        });
        // 事务提交后才交给后台，否则后台可能读不到新知识点（#140，决策 057）
        skillClassificationService.onKnowledgePointsCreated(draft.getUserId());
    }

    /** 学习缺口材料的名称前缀，后面接原知识点的标题；知识库详情的“来源”显示它 */
    static final String GAP_SOURCE_PREFIX = "学习缺口：";

    /**
     * 把评分页勾选的学习缺口建成草稿（#31，决策 053）：建一份 GAP 材料，题目就是这些缺口，再走和导入相同的抽取。
     * 抽取完成后由 {@link #onDraftExtracted} 自动确认。校验（是不是这次评分的缺口、只处理一次）由 chat 做。
     * <p>
     * 建材料和建草稿不在同一个事务里：{@link #create} 要在事务提交后才交给后台线程，套一层外部事务会让后台读不到批次。
     * 建草稿失败时会留下一份没有草稿的材料，不影响别的数据。
     *
     * @param originTitle 产生这些缺口的知识点标题，拼进材料名称
     * @param gaps        勾选的缺口，按评分建议中的顺序，至少一条
     * @return 草稿 id，前端用它轮询 {@link #get}
     */
    public long createGapDraft(long userId, String originTitle, List<String> gaps) {
        long sourceId = sourceService.createGapSource(userId, GAP_SOURCE_PREFIX + originTitle, gaps);
        return create(userId, new CreateDraftRequest(sourceId, null)).id();
    }

    /**
     * 抽取后台执行完一份草稿后，学习缺口的草稿全部成功就自动确认：全部接受，新知识点挪到学习顺序最前面（决策 053）。
     * 失败的不确认，等用户重试；重试执行完会再走到这里。
     * <p>
     * 和抽取在同一个后台线程里执行。自动确认出错时只记日志：草稿停在“等你确认”，用户可以手动确认（那样会排在最后）。
     */
    @EventListener
    public void onDraftExtracted(DraftExtractedEvent event) {
        ExtractionDraft draft = draftMapper.selectById(event.draftId());
        if (draft == null || draft.getConfirmedAt() != null || draft.getSourceId() == null
                || sourceService.getType(draft.getUserId(), draft.getSourceId()) != SourceType.GAP
                || statusOf(latestBatches(draft.getId())) != DraftStatus.READY) {
            return;
        }
        try {
            doConfirm(draft.getUserId(), draft.getId(), Set.of(), true);
        } catch (RuntimeException e) {
            log.warn("学习缺口草稿自动确认失败: draftId={}", draft.getId(), e);
        }
    }

    /** 条目的源码数据，按条目 id；题目条目没有，不在结果中（#90） */
    private Map<Long, ExtractionDraftItemCode> itemCodes(List<ExtractionDraftItem> items) {
        if (items.isEmpty()) {
            return Map.of();
        }
        return itemCodeMapper.selectList(new LambdaQueryWrapper<ExtractionDraftItemCode>()
                        .in(ExtractionDraftItemCode::getItemId, items.stream().map(ExtractionDraftItem::getId).toList()))
                .stream()
                .collect(Collectors.toMap(ExtractionDraftItemCode::getItemId, code -> code));
    }

    /**
     * 源码条目的细节、代码依据等复制到 kp_code（#90，决策 050）。kpIds 和 accepted 按顺序一一对应（create 的约定）；
     * 题目条目没有源码数据，跳过。在确认的事务中执行。
     */
    private void copyCode(List<ExtractionDraftItem> accepted, List<Long> kpIds, Long sourceId,
                          Map<Long, ExtractionDraftItemCode> codes) {
        if (sourceId == null) {
            return;
        }
        for (int i = 0; i < accepted.size(); i++) {
            ExtractionDraftItemCode code = codes.get(accepted.get(i).getId());
            if (code != null) {
                kpCodeMapper.insert(KpCode.of(kpIds.get(i), sourceId, code));
            }
        }
    }

    /** 锁住草稿这一行：同一份草稿的重试、确认请求依次执行。 */
    private ExtractionDraft lock(long draftId) {
        return draftMapper.selectOne(new LambdaQueryWrapper<ExtractionDraft>()
                .eq(ExtractionDraft::getId, draftId)
                .last("FOR UPDATE"));
    }

    /** 成功批次的条目，按批号、批内顺序排列，就是草稿中显示的顺序。 */
    private List<ExtractionDraftItem> orderedItems(List<ExtractionBatch> batches) {
        List<Long> readyIds = batches.stream()
                .filter(b -> b.getStatus() == BatchStatus.READY)
                .map(ExtractionBatch::getId)
                .toList();
        if (readyIds.isEmpty()) {
            return List.of();
        }
        Map<Long, List<ExtractionDraftItem>> byBatch = itemMapper.selectList(new LambdaQueryWrapper<ExtractionDraftItem>()
                        .in(ExtractionDraftItem::getBatchId, readyIds)
                        .orderByAsc(ExtractionDraftItem::getItemOrder))
                .stream()
                .collect(Collectors.groupingBy(ExtractionDraftItem::getBatchId));
        return readyIds.stream().flatMap(id -> byBatch.getOrDefault(id, List.of()).stream()).toList();
    }

    /** 成功批次的 covered 中引用的已有知识点。引用同一草稿中其他条目的，条目本身会生成知识点，不用另外关联。 */
    private Set<Long> coveredKnowledgePoints(List<ExtractionBatch> batches) {
        Set<Long> ids = new LinkedHashSet<>();
        for (ExtractionBatch batch : batches) {
            if (batch.getStatus() == BatchStatus.READY && batch.getCovered() != null) {
                for (ResolvedCovered c : jsonMapper.readValue(batch.getCovered(), ResolvedCovered[].class)) {
                    ids.addAll(c.knowledgePointIds());
                }
            }
        }
        return ids;
    }

    private void markDecision(List<Long> itemIds, ItemDecision decision) {
        if (itemIds.isEmpty()) {
            return;
        }
        itemMapper.update(new LambdaUpdateWrapper<ExtractionDraftItem>()
                .in(ExtractionDraftItem::getId, itemIds)
                .set(ExtractionDraftItem::getDecision, decision));
    }

    private ExtractionDraft find(long userId, long draftId) {
        ExtractionDraft draft = draftMapper.selectById(draftId);
        if (draft == null || draft.getUserId() != userId) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "草稿不存在");
        }
        return draft;
    }

    private static ExtractionBatch newBatch(ExtractionDraft draft, int batchNo, String questionsJson, Instant now) {
        ExtractionBatch batch = new ExtractionBatch();
        batch.setUserId(draft.getUserId());
        batch.setDraftId(draft.getId());
        batch.setBatchNo(batchNo);
        batch.setStatus(BatchStatus.PENDING);
        batch.setQuestions(questionsJson);
        batch.setAttempts(0);
        batch.setCreatedAt(now);
        return batch;
    }

    /** 每个批号取最新的一行（重试会新增行），按批号排列。 */
    private List<ExtractionBatch> latestBatches(long draftId) {
        return latestPerBatchNo(batchMapper.selectList(new LambdaQueryWrapper<ExtractionBatch>()
                .eq(ExtractionBatch::getDraftId, draftId)
                .orderByAsc(ExtractionBatch::getBatchNo)
                .orderByAsc(ExtractionBatch::getId)));
    }

    /** all 须按批号、id 排好；同一批号后出现的行覆盖先出现的，结果就是每批最新的一行。 */
    private static List<ExtractionBatch> latestPerBatchNo(List<ExtractionBatch> all) {
        Map<Integer, ExtractionBatch> latest = new LinkedHashMap<>();
        all.forEach(b -> latest.put(b.getBatchNo(), b));
        return List.copyOf(latest.values());
    }

    private static DraftStatus statusOf(List<ExtractionBatch> batches) {
        return DraftStatus.of(batches.stream().map(ExtractionBatch::getStatus).toList());
    }

    /** 按用户勾选的题号筛选，保持原文顺序。不传题号时为全部。 */
    static List<SourceQuestion> select(List<SourceQuestion> all, List<Integer> questionIds) {
        if (questionIds == null) {
            return all;
        }
        if (questionIds.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请至少选择一道题");
        }
        Set<Integer> wanted = new LinkedHashSet<>(questionIds);
        Set<Integer> unknown = new TreeSet<>(wanted);
        all.forEach(q -> unknown.remove(q.id()));
        if (!unknown.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "题号不存在：" + unknown);
        }
        return all.stream().filter(q -> wanted.contains(q.id())).toList();
    }

    /**
     * 转成抽取 prompt v5 的输入。题号沿用 source 中的题号；追问拼在同一行，
     * 如“说说 HashMap 的原理？（追问：为什么容量是 2 的幂？；1.8 为什么引入红黑树？）”。
     * 输入格式是一行一题，所以题目中的换行统一换成空格。
     */
    static ExtractionQuestion toExtractionQuestion(SourceQuestion q) {
        String text = oneLine(q.text());
        if (q.followUps() != null && !q.followUps().isEmpty()) {
            text += "（追问：" + q.followUps().stream().map(ExtractionDraftService::oneLine)
                    .collect(Collectors.joining("；")) + "）";
        }
        return new ExtractionQuestion(q.id(), text);
    }

    private static String oneLine(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }

    /**
     * items 已按批号、批内顺序排好（{@link #orderedItems}），order 在整份草稿内重新从 1 连续编号。
     * covered 只取成功的批次，按批号排列。确认之后状态为 CONFIRMED，否则由批次推算。
     */
    private DraftView toView(ExtractionDraft draft, List<ExtractionBatch> batches, List<ExtractionDraftItem> items) {
        List<BatchView> batchViews = new ArrayList<>();
        List<CoveredView> coveredViews = new ArrayList<>();
        // 成功的批次发给模型的题，用来找出没拆出知识点的
        List<ExtractionQuestion> readyQuestions = new ArrayList<>();
        for (ExtractionBatch batch : batches) {
            List<ExtractionQuestion> questions = List.of(
                    jsonMapper.readValue(batch.getQuestions(), ExtractionQuestion[].class));
            if (batch.getStatus() == BatchStatus.READY) {
                readyQuestions.addAll(questions);
                if (batch.getCovered() != null) {
                    for (ResolvedCovered c : jsonMapper.readValue(batch.getCovered(), ResolvedCovered[].class)) {
                        coveredViews.add(new CoveredView(c.questionId(), c.titles()));
                    }
                }
            }
            batchViews.add(new BatchView(batch.getBatchNo(), batch.getStatus(),
                    questions.stream().map(ExtractionQuestion::id).toList(),
                    BatchView.failureReason(batch.getStatus(), batch.getErrorCode())));
        }
        Map<Long, List<CodeEvidence>> evidence = evidenceOf(items);
        List<DraftItemView> itemViews = new ArrayList<>();
        for (ExtractionDraftItem item : items) {
            // 源码条目没有来源题号，存的是空字符串（决策 050）
            List<Integer> questionIds = item.getSourceQuestionIds().isEmpty() ? List.of()
                    : Arrays.stream(item.getSourceQuestionIds().split(",")).map(Integer::valueOf).toList();
            itemViews.add(new DraftItemView(item.getId(), itemViews.size() + 1, item.getTitle(), item.getSummary(),
                    item.getType(), questionIds, item.getDecision(), evidence.get(item.getId())));
        }
        DraftStatus status = draft.getConfirmedAt() != null ? DraftStatus.CONFIRMED : statusOf(batches);
        String sourceName = draft.getSourceId() == null ? null
                : sourceService.getNames(draft.getUserId(), Set.of(draft.getSourceId())).get(draft.getSourceId());
        return new DraftView(draft.getId(), draft.getSourceId(), sourceName, status, batchViews, itemViews, coveredViews,
                uncovered(readyQuestions, itemViews, coveredViews));
    }

    /** 源码条目的代码依据，按条目 id；题目条目没有这一行，不在结果中（#90）。 */
    private Map<Long, List<CodeEvidence>> evidenceOf(List<ExtractionDraftItem> items) {
        if (items.isEmpty()) {
            return Map.of();
        }
        return itemCodeMapper.selectList(new LambdaQueryWrapper<ExtractionDraftItemCode>()
                        .select(ExtractionDraftItemCode::getItemId, ExtractionDraftItemCode::getEvidence)
                        .in(ExtractionDraftItemCode::getItemId, items.stream().map(ExtractionDraftItem::getId).toList()))
                .stream()
                .collect(Collectors.toMap(ExtractionDraftItemCode::getItemId,
                        c -> List.of(jsonMapper.readValue(c.getEvidence(), CodeEvidence[].class))));
    }

    /** 成功的批次中，既没有条目引用、也没有标为已有的题，按原文顺序（#22） */
    private static List<UncoveredQuestion> uncovered(List<ExtractionQuestion> questions, List<DraftItemView> items,
                                                     List<CoveredView> covered) {
        Set<Integer> used = new HashSet<>();
        items.forEach(i -> used.addAll(i.sourceQuestionIds()));
        covered.forEach(c -> used.add(c.questionId()));
        return questions.stream()
                .filter(q -> !used.contains(q.id()))
                .map(q -> new UncoveredQuestion(q.id(), q.text()))
                .toList();
    }
}
