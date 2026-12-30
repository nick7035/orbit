package com.orbit.ai;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.chat.ChatRoom;
import com.orbit.chat.ChatService;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.task.TaskDtos;
import com.orbit.task.TaskRepository;
import com.orbit.task.TaskService;
import com.orbit.team.TeamAccess;

/**
 * 채팅 AI 요약과 할 일 제안.
 * 흐름: 팀원 확인 → 지난 요약 이후 메시지 읽기 → AI 서버 부르기 → 요약·제안 저장 → 사람이 수락하면 보드에 카드
 */
@Service
public class AiService {

    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** 처음 요약할 때는 최근 메시지 이만큼만 */
    static final int FIRST_LIMIT = 100;
    /** 지난 요약 이후 메시지가 아주 많으면 최근 이만큼만 (AI 서버는 500개까지 받아요) */
    static final int MAX_LIMIT = 300;
    /** 메시지 하나에서 보내는 글자 수. 긴 로그나 문서를 붙여 넣은 메시지는 앞부분만 봐요 */
    static final int MAX_MESSAGE_CHARS = 4_000;
    /** 한 번에 보내는 글자 수. 넘으면 앞에서부터 여기까지만 요약하고, 나머지는 다음 요약 차례예요 */
    static final int MAX_TOTAL_CHARS = 100_000;
    /** 겹치는 할 일을 거르려고 보내는 카드 제목 수 */
    static final int MAX_EXISTING_TASKS = 200;
    /** 채팅 요약: 한 사람이 한 시간에 부를 수 있는 횟수 */
    static final int SUMMARY_PER_HOUR = 20;

    private final ChatService chatService;
    private final TaskRepository taskRepository;
    private final TaskService taskService;
    private final TeamAccess teamAccess;
    private final AiRepository aiRepository;
    private final AiClient aiClient;
    private final TransactionTemplate tx;
    private final AiRateLimiter limiter;

    public AiService(ChatService chatService, TaskRepository taskRepository, TaskService taskService,
                     TeamAccess teamAccess, AiRepository aiRepository, AiClient aiClient, TransactionTemplate tx,
                     AiRateLimiter limiter) {
        this.chatService = chatService;
        this.taskRepository = taskRepository;
        this.taskService = taskService;
        this.teamAccess = teamAccess;
        this.aiRepository = aiRepository;
        this.aiClient = aiClient;
        this.tx = tx;
        this.limiter = limiter;
    }

    /**
     * 지난 요약 이후의 메시지를 요약해요.
     * AI 를 부르는 몇 초 동안 DB 트랜잭션을 잡고 있지 않도록, 저장할 때만 트랜잭션을 열어요.
     */
    public AiDtos.SummaryView summarize(long roomId, long userId) {
        ChatRoom room = chatService.requireRoom(roomId, userId); // 팀원이 아니면 403
        long teamId = room.getTeamId();

        Long lastId = aiRepository.lastSummarizedMessageId(roomId).orElse(null);
        List<AiRepository.Message> messages = fit(lastId == null
                ? aiRepository.textMessagesAfter(roomId, 0, FIRST_LIMIT)
                : aiRepository.textMessagesAfter(roomId, lastId, MAX_LIMIT));
        if (messages.isEmpty()) {
            throw new BusinessException(ErrorCode.AI_NO_NEW_MESSAGES);
        }

        limiter.check("chat-summary", userId, SUMMARY_PER_HOUR);
        List<TaskDtos.Member> members = taskRepository.findMembers(teamId);
        AiDtos.AiResult result = aiClient.summarize(new AiDtos.AiRequest(
                room.getName(),
                messages.stream().map(m -> new AiDtos.AiMessage(m.id(), m.sender(), m.content(),
                        m.sentAt() == null ? null : m.sentAt().atZoneSameInstant(SEOUL).toLocalDateTime().toString()))
                        .toList(),
                members.stream().map(m -> new AiDtos.AiMember(m.userId(), m.name())).toList(),
                taskRepository.findTasks(teamId).stream().map(TaskDtos.Task::title).limit(MAX_EXISTING_TASKS).toList(),
                LocalDate.now(SEOUL).toString()));

        long fromId = messages.getFirst().id();
        long toId = messages.getLast().id();
        AiDtos.SummaryContent content = new AiDtos.SummaryContent(
                nullToEmpty(result.decided()), nullToEmpty(result.discussing()), nullToEmpty(result.requests()),
                messages.size());

        return tx.execute(status -> {
            // 두 사람이 동시에 요약했으면 먼저 저장한 것만 남기고 그 요약을 돌려줘요
            aiRepository.lockRoom(roomId);
            // AI 를 기다리는 사이 방이나 팀에서 나갔으면, 그 뒤의 대화가 담긴 요약을 주지 않아요
            chatService.requireRoom(roomId, userId);
            if (!Objects.equals(lastId, aiRepository.lastSummarizedMessageId(roomId).orElse(null))) {
                return aiRepository.findLatestSummary(roomId, teamId).orElse(null);
            }
            long summaryId = aiRepository.insertSummary(roomId, userId, fromId, toId, content, result.model());
            for (AiDtos.AiTask t : nullToEmpty(result.tasks())) {
                if (t.title() == null || t.title().isBlank()) {
                    continue;
                }
                aiRepository.insertSuggestion(teamId, t.sourceMessageId(), new AiDtos.SuggestionPayload(
                        t.title().strip(), t.assigneeUserId(), t.assigneeName(), parseDate(t.dueDate()), t.reason(),
                        roomId));
            }
            return aiRepository.findSummary(summaryId, teamId)
                    .or(() -> aiRepository.findLatestSummary(roomId, teamId))
                    .orElse(null);
        });
    }

    /** AI 가 한 번에 읽을 만큼만: 긴 메시지는 자르고, 다 합쳐 너무 길면 오래된 것부터 담을 수 있는 데까지 */
    static List<AiRepository.Message> fit(List<AiRepository.Message> messages) {
        List<AiRepository.Message> out = new ArrayList<>();
        int total = 0;
        for (AiRepository.Message m : messages) {
            String text = m.content() == null || m.content().length() <= MAX_MESSAGE_CHARS ? m.content()
                    : m.content().substring(0, MAX_MESSAGE_CHARS) + "… (뒤는 생략)";
            total += text == null ? 0 : text.length();
            if (total > MAX_TOTAL_CHARS) {
                break;
            }
            out.add(new AiRepository.Message(m.id(), m.sender(), text, m.sentAt()));
        }
        return out;
    }

    /** 이 방의 가장 최근 요약. 없으면 null */
    @Transactional(readOnly = true)
    public AiDtos.SummaryView latest(long roomId, long userId) {
        ChatRoom room = chatService.requireRoom(roomId, userId);
        return aiRepository.findLatestSummary(roomId, room.getTeamId()).orElse(null);
    }

    /** 내가 들어갈 수 있는 방에서 나온 제안만 (비공개 방의 제안은 참여자만) */
    @Transactional(readOnly = true)
    public List<AiDtos.SuggestionView> suggestions(long teamId, String status, long userId) {
        teamAccess.requireMember(teamId, userId);
        return aiRepository.findSuggestions(teamId, status, chatService.enterableRoomIds(teamId, userId));
    }

    /**
     * 수락: 보드에 카드를 만들고(TaskService 규칙 그대로) 제안을 ACCEPTED 로.
     * 담당자는 팀장·관리자만 정할 수 있어서, 팀원이 수락하면 담당자 없이 제안으로 올라가요
     */
    @Transactional
    public AiDtos.SuggestionView accept(long teamId, long suggestionId, AiDtos.AcceptRequest edited, long userId) {
        boolean canAssign = teamAccess.requireMember(teamId, userId).canManage();
        AiRepository.Suggestion s = requirePending(teamId, suggestionId, userId);

        AiDtos.SuggestionPayload p = s.payload();
        Long assigneeId = edited != null ? edited.assigneeId() : p.assigneeId();
        TaskDtos.CreateRequest create = new TaskDtos.CreateRequest(edited != null ? edited.title() : p.title(), null,
                canAssign ? assigneeId : null, edited != null ? edited.dueDate() : p.dueDate());
        TaskDtos.Task task = taskService.create(teamId, create, userId);

        aiRepository.decide(suggestionId, AiRepository.ACCEPTED, task.id(), userId);
        return aiRepository.findSuggestionView(suggestionId).orElseThrow();
    }

    @Transactional
    public AiDtos.SuggestionView reject(long teamId, long suggestionId, long userId) {
        teamAccess.requireMember(teamId, userId);
        requirePending(teamId, suggestionId, userId);
        aiRepository.decide(suggestionId, AiRepository.REJECTED, null, userId);
        return aiRepository.findSuggestionView(suggestionId).orElseThrow();
    }

    private AiRepository.Suggestion requirePending(long teamId, long suggestionId, long userId) {
        Optional<AiRepository.Suggestion> locked = aiRepository.lockSuggestion(suggestionId);
        // 잠금을 기다리는 사이 방에서 나갔을 수 있어서, 들어갈 수 있는 방은 잠근 뒤에 읽어요
        Set<Long> rooms = chatService.enterableRoomIds(teamId, userId);
        AiRepository.Suggestion s = locked
                .filter(found -> found.teamId() == teamId) // 다른 팀의 제안은 없는 것처럼
                // 못 들어가는 방의 제안도 없는 것처럼 (처리됐는지도 알리지 않아요)
                .filter(found -> found.originRoomId() != null && rooms.contains(found.originRoomId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.AI_SUGGESTION_NOT_FOUND));
        if (!AiRepository.PENDING.equals(s.status())) {
            throw new BusinessException(ErrorCode.AI_SUGGESTION_DECIDED);
        }
        return s;
    }

    private static LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : new ArrayList<>(list);
    }
}
