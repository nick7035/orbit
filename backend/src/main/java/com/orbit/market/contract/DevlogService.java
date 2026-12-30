package com.orbit.market.contract;

import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.ai.AiClient;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.market.common.MarketImages;
import com.orbit.market.contract.ContractDtos.Role;
import com.orbit.market.contract.ContractRepository.ContractRow;
import com.orbit.market.contract.ContractRepository.MilestoneRow;
import com.orbit.market.contract.DevlogDtos.CaseList;
import com.orbit.market.contract.DevlogDtos.CasePage;
import com.orbit.market.contract.DevlogDtos.CaseReview;
import com.orbit.market.contract.DevlogDtos.Devlog;
import com.orbit.market.contract.DevlogDtos.DevlogForm;
import com.orbit.market.contract.DevlogDtos.DevlogPage;
import com.orbit.market.contract.DevlogDtos.Link;
import com.orbit.market.message.MessageService;
import com.orbit.market.profile.MarketRules;
import com.orbit.market.profile.ProfileDtos;
import com.orbit.market.profile.ProfileRepository;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;
import com.orbit.notification.NotificationType;

/**
 * 외주의 지금 상황 (12/14 정기회의 혼합안).
 *   작업자: 소식을 쓰거나 AI 초안을 받아 고친 뒤 "의뢰인에게 공유". 마지막에 올린 글은 작업하는 동안 고칠 수 있고, 지난 글은 그대로 남아요.
 *   의뢰인: 공유한 글만 보고, 크루가 물은 것에 답하면 외주 메시지에도 남아요 (분쟁 때 기록이 한곳에).
 *   강제하지 않아요: 꼭 해야 하는 건 단계 납품뿐이고, 소식은 노션 링크만 붙여도 돼요.
 * 끝난 외주는 의뢰인이 허락하면 마지막 사진만 작업자 포트폴리오에 "실제로 맡은 일" 로 보여요 (주고받은 글은 안 나가요).
 */
@Service
public class DevlogService {

    private static final Set<String> DISCLOSURES = Set.of("NONE", "RESULT");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final ContractRepository contracts;
    private final DevlogRepository repo;
    private final ProfileRepository profiles;
    private final NotificationService notifications;
    private final MessageService messages;
    private final AiClient ai;

    public DevlogService(ContractRepository contracts, DevlogRepository repo, ProfileRepository profiles,
                         NotificationService notifications, MessageService messages, AiClient ai) {
        this.contracts = contracts;
        this.repo = repo;
        this.profiles = profiles;
        this.notifications = notifications;
        this.messages = messages;
        this.ai = ai;
    }

    // ── 보기 ────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public DevlogPage page(long contractId, long userId) {
        ContractRow c = contract(contractId);
        Role role = role(c, userId);
        boolean client = role == Role.CLIENT;
        List<Devlog> items = repo.list(contractId, client);
        int unread = client ? (int) items.stream().filter(d -> d.readAt() == null).count() : 0;
        DevlogRepository.Disclosure d = repo.disclosure(contractId);
        return new DevlogPage(role, d.value(), d.at(), !client && writable(c), unread, items,
                repo.lastSharedAt(contractId));
    }

    // ── 작업자: 쓰기 ─────────────────────────────────────────

    @Transactional
    public Devlog create(long contractId, long userId, DevlogForm form) {
        ContractRow c = writerContract(contractId, userId);
        long id = repo.insert(c.id(), userId, fields(form), false, null);
        return repo.find(id).orElseThrow();
    }

    @Transactional
    public Devlog update(long contractId, long logId, long userId, DevlogForm form) {
        ContractRow c = writerContract(contractId, userId);
        Devlog d = mine(c, logId);
        if ("SHARED".equals(d.status())) {
            return updateShared(c.id(), d.id(), fields(form));
        }
        if (!repo.update(d.id(), fields(form))) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "그새 올라간 글이에요. 새로고침해 주세요");
        }
        return repo.find(d.id()).orElseThrow();
    }

    /**
     * 올린 상황을 그 자리에서 고쳐요. 끝난 일은 의뢰인이 사진을 보고 공개를 허락하므로 못 고치고,
     * 취소 요청·문의를 확인하는 동안에는 근거가 바뀌지 않게 막아요 (새로 올리는 건 돼요).
     */
    private Devlog updateShared(long contractId, long logId, DevlogRepository.Fields f) {
        contracts.lockContract(contractId); // 확정·취소 요청과 겹치지 않게
        if (!"IN_PROGRESS".equals(contract(contractId).status())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "끝난 일의 상황은 고칠 수 없어요");
        }
        if (contracts.findOpenCancel(contractId).isPresent() || contracts.openDisputeExists(contractId)) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE,
                    "취소 요청이나 문의를 확인하는 동안에는 올린 상황을 고칠 수 없어요. 새 상황으로 올려 주세요");
        }
        if (!repo.updateShared(logId, f)) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "지난 상황은 고칠 수 없어요. 새 상황으로 올려 주세요");
        }
        return repo.find(logId).orElseThrow();
    }

    @Transactional
    public void delete(long contractId, long logId, long userId) {
        ContractRow c = workerContract(contractId, userId);
        Devlog d = mine(c, logId);
        if (!repo.deleteDraft(d.id())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "이미 올린 상황은 지울 수 없어요");
        }
    }

    /** 의뢰인에게 공유: 이때부터 의뢰인이 외주 화면의 단계 안에서 보고 알림이 가요 */
    @Transactional
    public Devlog share(long contractId, long logId, long userId) {
        ContractRow c = writerContract(contractId, userId);
        Devlog d = mine(c, logId);
        if (!repo.share(d.id())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "이미 올린 상황이에요");
        }
        notifications.send(Notice.of(NotificationType.MARKET_DEVLOG, null, "지금 상황이 새로 올라왔어요")
                .body(c.title() + " · " + d.title()).link("/contracts/" + c.id() + "?tab=log").from(userId),
                List.of(c.clientId()));
        return repo.find(d.id()).orElseThrow();
    }

    /**
     * AI 초안: 팀 공간에서 이번 기간에 끝낸 할 일 · 계약 단계 · 커밋 메시지 · 올린 그림 이름 · 회의 요약을 모아
     * 의뢰인이 읽을 쉬운 말로 써 달라고 해요. 초안으로만 저장하고, 공유는 사람이 확인하고 눌러요.
     * 팀 대화·코드 내용·회의 원문은 넣지 않아요.
     */
    @Transactional
    public Devlog aiDraft(long contractId, long userId, DevlogDtos.DraftForm form) {
        ContractRow c = writerContract(contractId, userId);
        LocalDate today = LocalDate.now(SEOUL);
        LocalDate end = form != null && form.periodEnd() != null ? form.periodEnd() : today;
        LocalDate start = form != null && form.periodStart() != null ? form.periodStart()
                : repo.lastPeriodEnd(c.id()).map(x -> x.plusDays(1))
                        .orElse(c.startedAt() == null ? end.minusDays(6) : c.startedAt().atZoneSameInstant(SEOUL).toLocalDate());
        if (start.isAfter(end)) {
            start = end;
        }
        if (start.isBefore(end.minusDays(62))) {
            start = end.minusDays(62); // 너무 긴 기간은 두 달까지만
        }

        List<MilestoneRow> ms = contracts.findMilestones(c.id());
        List<DraftStep> steps = ms.stream().map(m -> new DraftStep(m.title(), m.status(),
                m.dueDate() == null ? null : m.dueDate().toString())).toList();
        Long team = contracts.workspaceTeamOf(c.id()).orElse(null);
        List<String> done = List.of();
        List<String> open = List.of();
        List<String> commits = List.of();
        List<String> images = List.of();
        List<String> minutes = List.of();
        int pct = 0;
        if (team != null) {
            done = repo.doneTasks(team, start, end);
            open = repo.openTasks(team);
            commits = repo.commits(team, start, end);
            images = repo.images(team, start, end);
            minutes = repo.minutes(team, start, end);
            int[] n = repo.taskCounts(team);
            pct = n[0] == 0 ? 0 : Math.round(n[1] * 100f / n[0]);
        }
        String previous = repo.list(c.id(), true).stream().findFirst().map(Devlog::title).orElse(null);
        DraftRequest req = new DraftRequest(c.title(), contracts.categoryOf(c.id()).orElse(null), start.toString(),
                end.toString(), pct, steps, done, open, commits, images, minutes, previous);
        DraftResult r = ai.post("/market/devlog", req, DraftResult.class);
        if (r == null || r.title() == null || r.title().isBlank()) {
            throw new BusinessException(ErrorCode.AI_FAILED, "AI 초안을 만들지 못했어요. 잠시 후 다시 해 주세요");
        }
        DevlogRepository.Fields f = new DevlogRepository.Fields(start, end, cut(r.title(), 200), cut(r.body(), 5000),
                cut(r.nextPlan(), 2000), null, List.of(), List.of());
        long id = repo.insert(c.id(), userId, f, true, cut(r.model(), 100));
        return repo.find(id).orElseThrow();
    }

    /** AI 서버로 보내는 자료 (모두 짧은 글. 코드·대화 원문은 없어요) */
    public record DraftStep(String title, String status, String dueDate) {
    }

    public record DraftRequest(String title, String category, String periodStart, String periodEnd, int progressPct,
                               List<DraftStep> steps, List<String> doneTasks, List<String> openTasks,
                               List<String> commits, List<String> images, List<String> minutes, String previousTitle) {
    }

    public record DraftResult(String title, String body, String nextPlan, String question, String model) {
    }

    // ── 의뢰인 ──────────────────────────────────────────────

    @Transactional
    public void read(long contractId, long logId, long userId) {
        ContractRow c = clientContract(contractId, userId);
        repo.markRead(shared(c, logId).id());
    }

    /** 크루가 물은 것에 답하기: 소식에 남기고, 외주 메시지에도 같은 글을 보내고, 작업자에게 알려요 */
    @Transactional
    public Devlog answer(long contractId, long logId, long userId, String answer) {
        ContractRow c = clientContract(contractId, userId);
        Devlog d = shared(c, logId);
        String text = MarketRules.text(answer, 2000, "답");
        if (text == null) {
            throw MarketRules.bad("답을 입력해 주세요");
        }
        repo.answer(d.id(), text);
        repo.markRead(d.id());
        contracts.threadOf(c.id()).ifPresent(thread -> messages.send(thread, userId,
                "[작업 소식 답] " + d.title() + (d.question() == null ? "" : "\nQ. " + d.question()) + "\nA. " + text));
        List<Long> to = c.teamId() != null ? contracts.teamMemberIds(c.teamId())
                : c.profileUserId() != null ? List.of(c.profileUserId()) : List.of();
        if (!to.isEmpty()) {
            notifications.send(Notice.of(NotificationType.MARKET_DEVLOG, c.teamId(), "의뢰인이 물어본 것에 답했어요")
                    .body(d.title() + " · " + cut(text, 80)).link("/contracts/" + c.id() + "?tab=log").from(userId), to);
        }
        return repo.find(d.id()).orElseThrow();
    }

    /** 의뢰인 공개 동의. 언제든 바꿀 수 있고, 바꾸면 사례에 바로 반영돼요 */
    @Transactional
    public DevlogPage setDisclosure(long contractId, long userId, String value) {
        ContractRow c = clientContract(contractId, userId);
        String v = value == null ? "" : value.strip().toUpperCase();
        if ("PROCESS".equals(v)) {
            v = "RESULT"; // 예전 화면의 "과정까지": 이제 과정은 공개하지 않아요
        }
        if (!DISCLOSURES.contains(v)) {
            throw MarketRules.bad("공개 범위는 NONE(공개 안 함) / RESULT(마지막 사진만) 중에서 골라 주세요");
        }
        repo.setDisclosure(c.id(), v);
        return page(contractId, userId);
    }

    // ── 끝난 외주 사례 (누구나) ──────────────────────────────

    /** 프로필의 사례 목록. 공개 안 한 프로필은 주인(본인·팀원)만 봐요 */
    @Transactional(readOnly = true)
    public CaseList cases(long profileId, Long userId) {
        ProfileDtos.Profile p = profiles.find(profileId)
                .orElseThrow(() -> MarketRules.notFound("마켓 프로필을 찾을 수 없어요"));
        if (!p.isPublic() && !owner(p, userId)) {
            return new CaseList(0, List.of());
        }
        return new CaseList(repo.sharedCount(profileId), repo.cases(profileId));
    }

    /** 사례 화면. 끝났고 의뢰인이 공개에 동의한 외주만. 의뢰인 이름·금액·내부 메모·물은 것은 빼요 */
    @Transactional(readOnly = true)
    public CasePage casePage(long contractId) {
        DevlogRepository.CaseRow r = repo.caseRow(contractId)
                .filter(x -> "COMPLETED".equals(x.status()) && !"NONE".equals(x.disclosure()))
                .orElseThrow(() -> MarketRules.notFound("공개된 사례를 찾을 수 없어요"));
        ProfileDtos.Profile p = profiles.find(r.profileId())
                .orElseThrow(() -> MarketRules.notFound("공개된 사례를 찾을 수 없어요"));
        CaseReview review = contracts.findReview(contractId)
                .map(v -> new CaseReview(v.rating(), v.content(), v.reply(), v.createdAt())).orElse(null);
        return new CasePage(r.contractId(), r.title(), r.category(), "RESULT", p.id(), p.name(), p.ownerType(),
                p.avatarUrl(), r.startedOn(), r.completedOn(), r.stepsApproved(), r.stepsTotal(),
                repo.casePhotos(contractId), review);
    }

    // ── 도우미 ──────────────────────────────────────────────

    private ContractRow contract(long contractId) {
        return contracts.findContract(contractId).orElseThrow(() -> new BusinessException(ErrorCode.CONTRACT_NOT_FOUND));
    }

    private Role role(ContractRow c, long userId) {
        return contracts.roleOf(c, userId).orElseThrow(() -> new BusinessException(ErrorCode.CONTRACT_NOT_FOUND));
    }

    private ContractRow workerContract(long contractId, long userId) {
        ContractRow c = contract(contractId);
        if (role(c, userId) != Role.WORKER) {
            throw new BusinessException(ErrorCode.CONTRACT_WORKER_ONLY);
        }
        return c;
    }

    private ContractRow writerContract(long contractId, long userId) {
        ContractRow c = workerContract(contractId, userId);
        if (!writable(c)) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "작업이 시작된 일에만 지금 상황을 올릴 수 있어요");
        }
        return c;
    }

    private ContractRow clientContract(long contractId, long userId) {
        ContractRow c = contract(contractId);
        if (role(c, userId) != Role.CLIENT) {
            throw new BusinessException(ErrorCode.CONTRACT_CLIENT_ONLY);
        }
        return c;
    }

    /** 작업 중이거나 끝난 외주 (끝난 뒤 마무리 소식도 쓸 수 있게) */
    private static boolean writable(ContractRow c) {
        return "IN_PROGRESS".equals(c.status()) || "COMPLETED".equals(c.status());
    }

    private Devlog mine(ContractRow c, long logId) {
        return repo.find(logId).filter(d -> d.contractId() == c.id())
                .orElseThrow(() -> MarketRules.notFound("올린 상황을 찾을 수 없어요"));
    }

    private Devlog shared(ContractRow c, long logId) {
        return repo.find(logId).filter(d -> d.contractId() == c.id() && "SHARED".equals(d.status()))
                .orElseThrow(() -> MarketRules.notFound("올린 상황을 찾을 수 없어요"));
    }

    private boolean owner(ProfileDtos.Profile p, Long userId) {
        if (userId == null) {
            return false;
        }
        return "TEAM".equals(p.ownerType()) ? contracts.isTeamMember(p.teamId(), userId) : Objects.equals(p.userId(), userId);
    }

    static DevlogRepository.Fields fields(DevlogForm form) {
        if (form == null) {
            throw MarketRules.bad("소식 내용을 보내 주세요");
        }
        String title = MarketRules.text(form.title(), 200, "소식 제목");
        if (title == null) {
            throw MarketRules.bad("소식 제목을 입력해 주세요");
        }
        if (form.periodStart() != null && form.periodEnd() != null && form.periodStart().isAfter(form.periodEnd())) {
            throw MarketRules.bad("기간의 시작이 끝보다 늦어요");
        }
        List<String> photos = new ArrayList<>();
        for (String url : form.photos() == null ? List.<String>of() : form.photos()) {
            String u = MarketImages.check(url, "화면 사진");
            if (u != null && !photos.contains(u)) {
                photos.add(u);
            }
        }
        if (photos.size() > 10) {
            throw MarketRules.bad("화면 사진은 10장까지예요");
        }
        List<Link> links = new ArrayList<>();
        for (Link l : form.links() == null ? List.<Link>of() : form.links()) {
            if (l == null || l.url() == null || l.url().isBlank()) {
                continue;
            }
            links.add(new Link(MarketRules.text(l.label(), 100, "링크 이름"), url(l.url())));
        }
        if (links.size() > 10) {
            throw MarketRules.bad("링크는 10개까지예요");
        }
        String body = MarketRules.text(form.body(), 5000, "한 일");
        return new DevlogRepository.Fields(form.periodStart(), form.periodEnd(), title, body == null ? "" : body,
                MarketRules.text(form.nextPlan(), 2000, "다음에 할 일"), MarketRules.text(form.question(), 1000, "확인 부탁"),
                photos, links);
    }

    /** http·https 주소만 (노션·피그마·유튜브·GitHub 등) */
    static String url(String raw) {
        String u = raw.strip();
        try {
            URI uri = new URI(u);
            String scheme = uri.getScheme();
            if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                    || uri.getHost() == null || u.length() > 500) {
                throw MarketRules.bad("링크는 http:// 또는 https:// 로 시작하는 주소만 넣을 수 있어요");
            }
            return u;
        } catch (java.net.URISyntaxException e) {
            throw MarketRules.bad("링크 주소가 올바르지 않아요");
        }
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
