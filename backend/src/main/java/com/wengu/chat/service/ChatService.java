package com.wengu.chat.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.wengu.chat.dto.ChatEvents;
import com.wengu.chat.dto.SendMessageRequest;
import com.wengu.chat.entity.Marker;
import com.wengu.chat.entity.Message;
import com.wengu.chat.entity.MessageRole;
import com.wengu.chat.entity.SessionType;
import com.wengu.chat.entity.StudySession;
import com.wengu.chat.mapper.MessageMapper;
import com.wengu.chat.mapper.StudySessionMapper;
import com.wengu.common.exception.BusinessException;
import com.wengu.common.result.ErrorCode;
import com.wengu.knowledge.dto.StudyMaterial;
import com.wengu.knowledge.service.KnowledgePointService;
import com.wengu.llm.dto.ChatTurn;
import com.wengu.llm.service.LlmException;
import com.wengu.llm.service.LlmService;
import com.wengu.review.dto.ReviewRecord;
import com.wengu.review.service.ReviewService;
import com.wengu.user.service.UserSettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 学习对话：学生回答、老师流式回复（决策 025）。
 * <p>
 * 校验在返回 Flux 之前同步完成，不符合时直接抛出 BusinessException，由全局异常处理器返回统一格式的 JSON；
 * 通过校验后才开始推送 SSE。
 * <p>
 * 模型生成和 HTTP 连接分开：保存回复的订阅先于推给前端的订阅建立，浏览器断开只取消后者，
 * 模型照常生成完、存进库，刷新后能看到完整的回复。
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    static final int MAX_CONTENT_LENGTH = 5000;

    /**
     * 原因不明时给用户看的提示（ui.md 第 7 节）。模型调用出错时改用分好类的提示，
     * 如“AI 模型太久没有回应，可以重试”（决策 032）
     */
    static final String ERROR_MESSAGE = "老师暂时没有回应，可以点重试";

    private final StudySessionService sessions;
    private final StudySessionMapper sessionMapper;
    private final MessageMapper messageMapper;
    private final KnowledgePointService knowledgePointService;
    private final ReviewService reviewService;
    private final RatingSuggestionService suggestions;
    private final LlmService llmService;
    private final UserSettingsService settingsService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final String studyPrompt = LearningChatPrompt.system();
    private final String codeStudyPrompt = CodeChatPrompt.system();
    private final String followUpPrompt = FollowUpPrompt.system();

    public ChatService(StudySessionService sessions, StudySessionMapper sessionMapper, MessageMapper messageMapper,
                       KnowledgePointService knowledgePointService, ReviewService reviewService,
                       RatingSuggestionService suggestions, LlmService llmService,
                       UserSettingsService settingsService, TransactionTemplate transactionTemplate, Clock clock) {
        this.sessions = sessions;
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.knowledgePointService = knowledgePointService;
        this.reviewService = reviewService;
        this.suggestions = suggestions;
        this.llmService = llmService;
        this.settingsService = settingsService;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    /**
     * 生成老师的下一条回复：会话刚开始时的第一句，或者上一条回复出错后重试。
     *
     * @throws BusinessException 已经轮到学生回答时为 CONFLICT
     */
    public Flux<ServerSentEvent<Object>> reply(long userId, long sessionId) {
        StudySession session = openSession(userId, sessionId);
        List<Message> messages = sessions.messages(sessionId);
        if (!messages.isEmpty() && messages.getLast().getRole() == MessageRole.ASSISTANT) {
            throw new BusinessException(ErrorCode.CONFLICT, "老师已经回复了，等你回答");
        }
        // 接着问没有开场白，学生先问
        if (messages.isEmpty() && session.getType() == SessionType.FOLLOW_UP) {
            throw new BusinessException(ErrorCode.CONFLICT, "先提一个问题");
        }
        begin(sessionId);
        try {
            return stream(session, messages);
        } catch (RuntimeException | Error e) {
            sessions.finishReply(sessionId);
            throw e;
        }
    }

    /**
     * 学生回答（接着问时是提问），老师流式回复。按会话类型附上提示：学习对话倒数第二次、最后一次回答附轮数提示
     * （决策 008 第 3 条），接着问第 26 次提问时提醒可以先回去。
     */
    public Flux<ServerSentEvent<Object>> send(long userId, long sessionId, SendMessageRequest request) {
        String content = request == null || request.content() == null ? "" : request.content().strip();
        if (content.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "回答不能为空");
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "回答太长了，最多 " + MAX_CONTENT_LENGTH + " 字");
        }
        StudySession session = openSession(userId, sessionId);
        List<Message> messages = sessions.messages(sessionId);
        requireStudentTurn(session, messages);
        int answers = (int) messages.stream().filter(m -> m.getRole() == MessageRole.USER).count() + 1;
        String note = session.getType() == SessionType.FOLLOW_UP ? FollowUpPrompt.turnNote(answers)
                : LearningChatPrompt.turnNote(answers, maxStudyAnswers(
                knowledgePointService.studyMaterial(session.getUserId(), session.getKpId())));
        return answer(session, messages, content, note);
    }

    /** 学习对话的回答上限：普通知识点是面试版的 4 次（#149），源码知识点保留 8 次 */
    private static int maxStudyAnswers(StudyMaterial material) {
        return material.code() != null ? CodeChatPrompt.MAX_ANSWERS : LearningChatPrompt.MAX_ANSWERS;
    }

    /**
     * “这个我会，直接完整作答”：跳过讲解，直接进入完整作答，照常评分（决策 018）。
     *
     * @throws BusinessException 不是学习对话、或者已经在完整作答时为 CONFLICT
     */
    public Flux<ServerSentEvent<Object>> skipExplanation(long userId, long sessionId) {
        StudySession session = openSession(userId, sessionId);
        if (session.getType() != SessionType.STUDY) {
            throw new BusinessException(ErrorCode.CONFLICT, "接着问不需要跳过讲解");
        }
        List<Message> messages = sessions.messages(sessionId);
        requireStudentTurn(session, messages);
        if (messages.getLast().getMarker() == Marker.RESTATE) {
            throw new BusinessException(ErrorCode.CONFLICT, "已经在完整作答了");
        }
        sessionMapper.update(new LambdaUpdateWrapper<StudySession>()
                .eq(StudySession::getId, sessionId)
                .set(StudySession::getSkippedExplanation, true));
        return answer(session, messages, LearningChatPrompt.SKIP_MESSAGE, LearningChatPrompt.SKIP_NOTE);
    }

    /** @throws BusinessException 会话不存在时为 NOT_FOUND，已经结束时为 CONFLICT */
    private StudySession openSession(long userId, long sessionId) {
        StudySession session = sessions.find(userId, sessionId);
        if (session.getEndedAt() != null) {
            throw new BusinessException(ErrorCode.CONFLICT, session.getType() == SessionType.FOLLOW_UP
                    ? "这次聊得比较多了，可以先回去，把聊到的新知识加入复习，明天接着学"
                    : "这次学习已经结束");
        }
        return session;
    }

    /** 轮到学生说话：最后一条是老师的回复。学习对话要等老师先开口，接着问由学生先问。 */
    private static void requireStudentTurn(StudySession session, List<Message> messages) {
        if (messages.isEmpty()) {
            if (session.getType() == SessionType.FOLLOW_UP) {
                return;
            }
            throw new BusinessException(ErrorCode.CONFLICT, "老师还没有开始");
        }
        if (messages.getLast().getRole() != MessageRole.ASSISTANT) {
            throw new BusinessException(ErrorCode.CONFLICT, "老师还没有回复上一条，请先重试");
        }
    }

    /** 同一个会话同时只生成一条回复：两个请求同时到达时，后到的直接拒绝。 */
    private void begin(long sessionId) {
        if (!sessions.tryStartReply(sessionId)) {
            throw new BusinessException(ErrorCode.CONFLICT, "老师还在回复，请稍等");
        }
    }

    /** 先存学生的消息、记一次活动，再生成回复。 */
    private Flux<ServerSentEvent<Object>> answer(StudySession session, List<Message> messages, String content,
                                                 String modelNote) {
        begin(session.getId());
        try {
            Instant now = Instant.now(clock);
            Message message = new Message();
            message.setUserId(session.getUserId());
            message.setSessionId(session.getId());
            message.setRole(MessageRole.USER);
            message.setContent(content);
            message.setModelNote(modelNote);
            message.setCreatedAt(now);
            messageMapper.insert(message);
            sessions.recordActivity(session.getId(), now);

            List<Message> history = new ArrayList<>(messages);
            history.add(message);
            return stream(session, history);
        } catch (RuntimeException | Error e) {
            sessions.finishReply(session.getId());
            throw e;
        }
    }

    /**
     * 不同会话类型的对话规则：system prompt、发给模型的历史、随机性、回答（提问）的上限。
     *
     * @param endOnMarker 模型输出【学习结束】时是否结束会话；接着问没有这个标记
     */
    private record Rules(String system, List<ChatTurn> history, double temperature, int maxAnswers,
                         boolean endOnMarker) {
    }

    private Rules rules(StudySession session, List<Message> messages) {
        StudyMaterial material = knowledgePointService.studyMaterial(session.getUserId(), session.getKpId());
        String teacherName = settingsService.get(session.getUserId()).teacherName();
        return switch (session.getType()) {
            // 源码知识点（#90）换成源码的 prompt 和第一条消息，回答上限也不同（#149）
            case STUDY -> material.code() != null
                    ? new Rules(LearningChatPrompt.withTeacherName(codeStudyPrompt, teacherName),
                    CodeChatPrompt.history(material, review(session), messages),
                    LearningChatPrompt.TEMPERATURE, maxStudyAnswers(material), true)
                    : new Rules(LearningChatPrompt.withTeacherName(studyPrompt, teacherName),
                    LearningChatPrompt.history(material, review(session), messages),
                    LearningChatPrompt.TEMPERATURE, maxStudyAnswers(material), true);
            case FOLLOW_UP -> new Rules(LearningChatPrompt.withTeacherName(followUpPrompt, teacherName),
                    FollowUpPrompt.history(material, sessions.messages(session.getParentSessionId()), messages),
                    FollowUpPrompt.TEMPERATURE, FollowUpPrompt.MAX_QUESTIONS, false);
            case QUESTION -> throw new BusinessException(ErrorCode.BAD_REQUEST, "从一个问题开始还没有实现");
        };
    }

    /** 复习时参考最近几次学习会话中问过的问题 */
    static final int REVIEW_SESSIONS = 3;

    /**
     * 复习时附在第一条消息里的学习情况（#21，决策 035）；这个知识点还没评过分、是第一次学习时为 null。
     * 每一轮都重新算，不存库：只看这次之前的会话，算出来的结果不会变。
     */
    private LearningChatPrompt.Review review(StudySession session) {
        List<ReviewRecord> ratings = reviewService.reviewsOf(session.getUserId(), List.of(session.getKpId()));
        if (ratings.isEmpty()) {
            return null;
        }
        List<StudySession> earlier = sessions.earlierStudySessions(session, REVIEW_SESSIONS);
        // 要求完整作答和收尾的回复每次都一样，不算“问过的问题”
        List<String> teacherReplies = earlier.reversed().stream()
                .flatMap(s -> sessions.messages(s.getId()).stream())
                .filter(m -> m.getRole() == MessageRole.ASSISTANT && m.getMarker() == null)
                .map(Message::getContent)
                .toList();
        List<String> weakPoints = earlier.isEmpty() ? List.of() : suggestions.weakPoints(earlier.getFirst().getId());
        return new LearningChatPrompt.Review(ratings.size(), ratings.getFirst().rating(),
                LearningChatPrompt.askedQuestions(teacherReplies), weakPoints);
    }

    /** 调用模型生成回复：推给前端的是去掉标记的文字，生成完存库并推送 done；出错推送 error。 */
    private Flux<ServerSentEvent<Object>> stream(StudySession session, List<Message> messages) {
        long sessionId = session.getId();
        Rules rules = rules(session, messages);
        int answers = (int) messages.stream().filter(m -> m.getRole() == MessageRole.USER).count();
        MarkerFilter filter = new MarkerFilter();

        // cache：模型只调用一次，保存和推送两个订阅共用；标记的过滤在 cache 之前，每段只处理一次
        Flux<String> visible = llmService.stream(rules.system(), rules.history(), rules.temperature())
                .map(filter::push)
                .concatWith(Mono.fromCallable(filter::finish))
                .filter(text -> !text.isEmpty())
                .cache();
        // 存库是阻塞的 JDBC 调用，不能在模型客户端的网络线程上做
        Mono<Saved> saved = visible
                .then(Mono.fromCallable(() -> saveReply(session, filter, rules, answers))
                        .subscribeOn(Schedulers.boundedElastic()))
                .doFinally(signal -> sessions.finishReply(sessionId))
                .cache();
        // 先订阅保存，再把推送的 Flux 交给前端：浏览器断开只取消推送，不影响生成和保存
        saved.subscribe(s -> { }, e -> log.warn("会话 {} 的回复生成失败：{}", sessionId, e.toString()));

        return visible.map(ChatEvents::delta)
                .concatWith(saved.map(s -> ChatEvents.done(s.messageId(), s.marker(), s.ended())))
                .onErrorResume(e -> Flux.just(ChatEvents.error(e instanceof LlmException ? e.getMessage() : ERROR_MESSAGE)));
    }

    private record Saved(long messageId, Marker marker, boolean ended) {
    }

    /**
     * 存下老师的回复，记一次活动；学习对话输出了【学习结束】、或者学生已回答到上限时结束会话。
     *
     * @throws LlmException 去掉标记后没有正文（这时不存，学生可以重试）。完全没有输出的，LlmService 已经报过空正文
     */
    private Saved saveReply(StudySession session, MarkerFilter filter, Rules rules, int answers) {
        String content = filter.content();
        Marker marker = filter.marker();
        if (content.isEmpty()) {
            throw new LlmException(ErrorCode.LLM_EMPTY_RESPONSE);
        }
        Instant now = Instant.now(clock);
        boolean ended = (rules.endOnMarker() && marker == Marker.END) || answers >= rules.maxAnswers();
        return transactionTemplate.execute(status -> {
            Message message = new Message();
            message.setUserId(session.getUserId());
            message.setSessionId(session.getId());
            message.setRole(MessageRole.ASSISTANT);
            message.setContent(content);
            message.setMarker(marker);
            message.setCreatedAt(now);
            messageMapper.insert(message);
            sessions.recordActivity(session.getId(), now);
            if (ended) {
                sessionMapper.update(new LambdaUpdateWrapper<StudySession>()
                        .eq(StudySession::getId, session.getId())
                        .set(StudySession::getEndedAt, now));
            }
            return new Saved(message.getId(), marker, ended);
        });
    }
}
