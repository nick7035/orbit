package com.orbit.market.request;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.market.admin.MarketAdminActions;
import com.orbit.market.common.MarketAccess;
import com.orbit.market.common.MarketAccess.ProfileBrief;
import com.orbit.market.common.MarketCodes.ApplicationStatus;
import com.orbit.market.common.MarketCodes.BudgetType;
import com.orbit.market.common.MarketCodes.Category;
import com.orbit.market.common.MarketCodes.RequestScope;
import com.orbit.market.common.MarketCodes.RequestStatus;
import com.orbit.market.common.MarketCodes;
import com.orbit.market.common.MarketNotifier;
import com.orbit.market.common.MilestonePlan;
import com.orbit.market.common.MilestonePlan.Step;
import com.orbit.market.contract.ContractDtos.ContractDraft;
import com.orbit.market.contract.ContractDtos.ContractStarted;
import com.orbit.market.contract.ContractDtos.Source;
import com.orbit.market.contract.ContractService;
import com.orbit.market.profile.MarketRules;
import com.orbit.market.request.RequestDtos.ApplicationForm;
import com.orbit.market.request.RequestDtos.ApplicationView;
import com.orbit.market.request.RequestDtos.ApplyOption;
import com.orbit.market.request.RequestDtos.AttachmentView;
import com.orbit.market.request.RequestDtos.InviteCandidate;
import com.orbit.market.request.RequestDtos.MyApplication;
import com.orbit.market.request.RequestDtos.MyTerms;
import com.orbit.market.request.RequestDtos.RequestDetail;
import com.orbit.market.request.RequestDtos.RequestForm;
import com.orbit.market.request.RequestDtos.RequestSummary;
import com.orbit.market.request.RequestRepository.ApplicationRow;
import com.orbit.market.request.RequestRepository.AttachmentRow;
import com.orbit.market.request.RequestRepository.RequestRow;
import com.orbit.market.request.RequestRepository.RequestValues;
import com.orbit.market.service.ShopDtos;
import com.orbit.notification.NotificationType;

/**
 * 공개 의뢰 · 지원 · "이 팀으로 결정" (마켓 B).
 *
 * <p>남의 의뢰는 있는지도 알려 주지 않아요 (404). 의뢰인만 할 수 있는 일은 403.
 */
@Service
public class RequestService {

    private static final int MAX_ATTACHMENTS = 10;
    private static final long MAX_ATTACHMENT_BYTES = 50L * 1024 * 1024;

    private final RequestRepository requests;
    private final StudioRepository inbox;
    private final MarketAccess access;
    private final MilestonePlan plan;
    private final ContractService contracts;
    private final StorageService storage;
    private final MarketNotifier notifier;
    private final RequestAlertService alerts;
    private final MarketAdminActions adminActions;

    public RequestService(RequestRepository requests, StudioRepository inbox, MarketAccess access, MilestonePlan plan,
                          ContractService contracts, StorageService storage, MarketNotifier notifier,
                          RequestAlertService alerts, MarketAdminActions adminActions) {
        this.requests = requests;
        this.inbox = inbox;
        this.access = access;
        this.plan = plan;
        this.contracts = contracts;
        this.storage = storage;
        this.notifier = notifier;
        this.alerts = alerts;
        this.adminActions = adminActions;
    }

    // ── 일 맡기기·고치기 ─────────────────────────────────

    @Transactional
    public RequestDetail create(long userId, RequestForm form) {
        List<Long> byEmail = inviteProfilesByEmail(form.inviteEmails(), userId);
        RequestValues v = validate(form, !byEmail.isEmpty(), null);
        long id = requests.insert(userId, v);
        applyInvites(id, v.scope(), form.inviteProfileIds(), byEmail, userId);
        alerts.announce(id, userId, v);
        return detail(id, userId);
    }

    @Transactional
    public RequestDetail update(long requestId, long userId, RequestForm form) {
        RequestRow r = ownRequestForUpdate(requestId, userId);
        if (!RequestStatus.OPEN.name().equals(r.status())) {
            throw new BusinessException(ErrorCode.REQUEST_NOT_OPEN, "견적을 받는 중인 의뢰만 고칠 수 있어요");
        }
        List<Long> byEmail = inviteProfilesByEmail(form.inviteEmails(), userId);
        RequestValues v = validate(form, !byEmail.isEmpty(), r);
        requests.update(requestId, v);
        applyInvites(requestId, v.scope(), form.inviteProfileIds(), byEmail, userId);
        alerts.announce(requestId, userId, v);
        return detail(requestId, userId);
    }

    /** 모집 마감 (지원은 더 받지 않고, 지원한 팀 중에서 결정은 할 수 있어요) */
    @Transactional
    public RequestDetail close(long requestId, long userId) {
        RequestRow r = ownRequestForUpdate(requestId, userId);
        if (!RequestStatus.OPEN.name().equals(r.status())) {
            throw new BusinessException(ErrorCode.REQUEST_NOT_OPEN);
        }
        requests.setStatus(requestId, RequestStatus.CLOSED.name());
        return detail(requestId, userId);
    }

    /**
     * 의뢰 지우기 (의뢰인만). 진행 중인 외주가 있으면 못 지워요 (취소된 외주의 의뢰는 지울 수 있어요).
     * 결과를 기다리던 지원자에게는 알려 줘요.
     */
    @Transactional
    public void delete(long requestId, long userId) {
        remove(ownRequestForUpdate(requestId, userId), "의뢰인이 의뢰를 내렸어요", userId);
    }

    /** 관리자가 멈춘 의뢰를 지울 때 (MarketAdminService). 권한은 부르는 쪽이 확인해요 */
    @Transactional
    public void deleteByAdmin(long requestId) {
        RequestRow r = requests.findForUpdate(requestId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "의뢰를 찾을 수 없어요"));
        remove(r, "관리자가 의뢰를 내렸어요", null);
    }

    private void remove(RequestRow r, String why, Long actorId) {
        long requestId = r.id();
        if (requests.hasLiveContract(requestId)) {
            throw new BusinessException(ErrorCode.REQUEST_NOT_OPEN,
                    "진행 중인 외주가 있는 의뢰는 지울 수 없어요. 외주를 취소한 뒤 지워 주세요");
        }
        List<Long> waiting = requests.undecidedApplicants(requestId);
        List<String> keys = requests.attachmentKeys(requestId);
        requests.delete(requestId);
        for (Long pid : waiting) {
            notifier.toProfile(NotificationType.MARKET_QUOTE, pid, "'" + r.title() + "' 의뢰가 삭제됐어요", why, "/market/requests", actorId);
        }
        com.orbit.common.AfterCommit.run(() -> keys.forEach(k -> {
            try {
                storage.delete(k);
            } catch (RuntimeException ignored) {
                // 저장소 정리는 실패해도 괜찮아요 (목록에서는 이미 빠졌어요)
            }
        }));
    }

    /** 마감했던 의뢰를 다시 모집 */
    @Transactional
    public RequestDetail reopen(long requestId, long userId) {
        RequestRow r = ownRequestForUpdate(requestId, userId);
        if (!RequestStatus.CLOSED.name().equals(r.status())) {
            throw new BusinessException(ErrorCode.REQUEST_NOT_OPEN, "마감한 의뢰만 다시 열 수 있어요");
        }
        requireNotStopped(requestId);
        requests.setStatus(requestId, RequestStatus.OPEN.name());
        requests.extendRecruitIfEnded(requestId, AUTO_RECRUIT_DAYS); // 모집 기간이 끝났으면 마감일 없이 다시 받아요
        return detail(requestId, userId);
    }

    /** 30일 더 받기: 마감일을 정하지 않은 의뢰만. 정한 의뢰는 고치기에서 날짜를 바꿔요 */
    @Transactional
    public RequestDetail extend(long requestId, long userId) {
        RequestRow r = ownRequestForUpdate(requestId, userId);
        if (!RequestStatus.OPEN.name().equals(r.status())) {
            throw new BusinessException(ErrorCode.REQUEST_NOT_OPEN);
        }
        if (!r.recruitAuto()) {
            throw bad("견적 마감일을 정한 의뢰예요. 의뢰 고치기에서 날짜를 바꿔 주세요");
        }
        requests.extendRecruit(requestId, AUTO_RECRUIT_DAYS);
        return detail(requestId, userId);
    }

    /** 예산 방식·지원 범위 검사. DB check 도 막아 주지만, 화면에 보여 줄 문구는 여기서 */
    private RequestValues validate(RequestForm f, boolean emailInvites, RequestRow before) {
        Category category = MarketCodes.parse(Category.class, f.category(), "분야"); // 비우면 '기타'
        BudgetType budget = MarketCodes.require(BudgetType.class, f.budgetType(), "예산 방식");
        RequestScope scope = MarketCodes.parse(RequestScope.class, f.scope(), "견적 받을 대상");
        if (scope == null) {
            scope = RequestScope.ALL;
        }
        Integer min = f.budgetMin();
        Integer max = f.budgetMax();
        switch (budget) {
            case FIXED -> {
                if (min == null || min <= 0) {
                    throw bad("고정 금액을 입력해 주세요");
                }
                max = null;
            }
            case RANGE -> {
                if (min == null || max == null) {
                    throw bad("예산 범위의 최소·최대 금액을 모두 입력해 주세요");
                }
                if (min < 0) {
                    throw bad("최소 금액은 0원 이상이에요");
                }
                if (min > max) {
                    throw bad("최소 금액이 최대 금액보다 클 수 없어요");
                }
            }
            case QUOTE -> {
                min = null;
                max = null;
            }
        }
        // 모집 마감일: 오늘 ~ 60일 뒤. 비우면 전문가를 고를 때까지 받고, 잊힌 의뢰가 남지 않게 30일 뒤에 알아서 끝나요
        // (이미 그렇게 받고 있는 의뢰를 고칠 때는 끝나는 날을 그대로 둬요)
        LocalDate today = LocalDate.now();
        boolean auto = f.recruitUntil() == null;
        LocalDate recruitUntil = !auto ? f.recruitUntil()
                : before != null && before.recruitAuto() && !recruitEnded(before) ? before.recruitUntil()
                : today.plusDays(AUTO_RECRUIT_DAYS);
        if (recruitUntil.isBefore(today)) {
            throw bad("견적 마감일은 오늘 이후로 골라 주세요");
        }
        if (recruitUntil.isAfter(today.plusDays(MAX_RECRUIT_DAYS))) {
            throw bad("견적 받는 기간은 " + MAX_RECRUIT_DAYS + "일까지 정할 수 있어요");
        }
        // 희망 작업 기간: 외주가 시작된 날부터 며칠 (비우면 협의)
        if (f.workDays() != null && (f.workDays() < 1 || f.workDays() > 365)) {
            throw bad("희망 작업 기간은 1 ~ 365일로 적어 주세요");
        }
        List<String> deliverables = new ArrayList<>();
        if (f.deliverables() != null) {
            for (String d : f.deliverables()) {
                if (d != null && !d.isBlank()) {
                    if (d.length() > 200) {
                        throw bad("받고 싶은 작업물 한 줄은 200자까지예요");
                    }
                    deliverables.add(d.trim());
                }
            }
        }
        if (deliverables.size() > 30) {
            throw bad("받고 싶은 작업물은 30개까지 적을 수 있어요");
        }
        if (scope == RequestScope.INVITED_ONLY && !emailInvites
                && (f.inviteProfileIds() == null || f.inviteProfileIds().stream().noneMatch(java.util.Objects::nonNull))) {
            throw bad("의뢰를 맡길 전문가를 골라 주세요");
        }
        return new RequestValues(category == null ? null : category.name(), f.title().trim(), f.description().trim(), recruitUntil, auto, f.workDays(),
                deliverables.toArray(String[]::new), budget.name(), min, max, scope.name(),
                com.orbit.market.common.MarketImages.check(f.coverUrl(), "의뢰 대표 사진"),
                brief(f.brief()), f.skills() == null ? null : MarketRules.words(f.skills(), 20, 50, "기술").toArray(String[]::new));
    }

    private static final int MAX_BRIEF = 12;
    private static final java.util.regex.Pattern BRIEF_KEY = java.util.regex.Pattern.compile("[a-z]{1,20}");
    private static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();

    /** 질문에 답한 것 → 저장할 글 (null 이면 그대로 두기). 빈 답은 빼고, 같은 질문은 하나만 */
    static String brief(List<RequestDtos.BriefItem> items) {
        if (items == null) {
            return null;
        }
        java.util.Map<String, RequestDtos.BriefItem> out = new java.util.LinkedHashMap<>();
        for (RequestDtos.BriefItem b : items) {
            if (b == null || b.value() == null || b.value().isBlank()) {
                continue;
            }
            if (b.key() == null || !BRIEF_KEY.matcher(b.key()).matches() || b.label() == null || b.label().isBlank()
                    || b.label().length() > 40) {
                throw bad("질문 모양이 올바르지 않아요");
            }
            if (b.value().strip().length() > 300) {
                throw bad("'" + b.label() + "' 답은 300자까지예요");
            }
            out.put(b.key(), new RequestDtos.BriefItem(b.key(), b.label().strip(), b.value().strip()));
        }
        if (out.size() > MAX_BRIEF) {
            throw bad("질문은 " + MAX_BRIEF + "개까지 담을 수 있어요");
        }
        return JSON.writeValueAsString(out.values());
    }

    private static final int MAX_EMAIL_INVITES = 10;
    private static final java.util.regex.Pattern EMAIL =
            java.util.regex.Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    /**
     * 작업자 초대 이메일 → 의뢰를 받을 프로필 id (개인 프로필 먼저, 없으면 그 사람이 팀장인 팀 프로필).
     * 가입하지 않았거나 마켓 프로필이 없으면 화면에 그대로 보여 줄 문구로 막아요.
     */
    private List<Long> inviteProfilesByEmail(List<String> emails, long clientId) {
        if (emails == null || emails.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String e : emails) {
            if (e != null && !e.isBlank()) {
                unique.add(e.strip().toLowerCase(java.util.Locale.ROOT));
            }
        }
        if (unique.size() > MAX_EMAIL_INVITES) {
            throw bad("이메일 초대는 한 번에 " + MAX_EMAIL_INVITES + "명까지예요");
        }
        List<Long> ids = new ArrayList<>();
        for (String email : unique) {
            if (email.length() > 255 || !EMAIL.matcher(email).matches()) {
                throw bad("'" + email + "' 은(는) 이메일 형식이 아니에요");
            }
            long uid = requests.userIdByEmail(email)
                    .orElseThrow(() -> bad("'" + email + "' 로 가입한 사람이 없어요"));
            if (uid == clientId) {
                throw bad("내 이메일로는 초대할 수 없어요");
            }
            long pid = requests.inviteProfileOf(uid)
                    .orElseThrow(() -> bad("'" + email + "' 님은 아직 마켓 프로필이 없어요. 프로필을 만든 뒤 초대할 수 있어요"));
            if (access.isProfileMember(pid, clientId)) {
                throw bad("내 프로필은 초대할 수 없어요");
            }
            if (!ids.contains(pid)) {
                ids.add(pid);
            }
        }
        return ids;
    }

    /**
     * 초대 정리. "초대한 팀만" 이면 고른 팀 + 이메일 초대로 초대 대상을 맞춰요.
     * 다른 범위면 이메일로 초대한 작업자만 더해요 (예전 초대는 그대로 둬요).
     * 새로 초대된 프로필은 의뢰함에 넣고 알려요.
     */
    private void applyInvites(long requestId, String scope, List<Long> ids, List<Long> byEmail, long clientId) {
        RequestRow r = requests.find(requestId).orElseThrow();
        if (!RequestScope.INVITED_ONLY.name().equals(scope)) {
            for (Long pid : byEmail) {
                if (requests.addInvite(requestId, pid)) {
                    notifyInvited(pid, r, clientId);
                }
            }
            return;
        }
        List<Long> all = new ArrayList<>(ids == null ? List.of() : ids);
        all.addAll(byEmail);
        List<Long> unique = new ArrayList<>(new LinkedHashSet<>(all.stream().filter(Objects::nonNull).toList()));
        List<Long> existing = requests.existingProfiles(unique);
        if (existing.size() != unique.size()) {
            throw new BusinessException(ErrorCode.MARKET_PROFILE_NOT_FOUND, "초대할 전문가 중에 없는 프로필이 있어요");
        }
        // 목록에서 고른 팀은 공개 프로필만 (비공개 프로필 번호를 짐작해 초대하지 못하게).
        // 이메일로 찾은 사람은 그 사람을 아는 거라 비공개여도 돼요
        List<Long> picked = unique.stream().filter(pid -> !byEmail.contains(pid)).toList();
        if (requests.invitableProfiles(picked, requestId).size() != picked.size()) {
            throw new BusinessException(ErrorCode.MARKET_PROFILE_NOT_FOUND, "초대할 전문가 중에 없는 프로필이 있어요");
        }
        for (Long pid : existing) {
            if (access.isProfileMember(pid, clientId)) {
                throw bad("내 프로필은 초대할 수 없어요");
            }
        }
        List<Long> added = requests.replaceInvites(requestId, existing);
        for (Long pid : added) {
            notifyInvited(pid, r, clientId);
        }
    }

    /** 초대받은 프로필의 의뢰함에 넣고 알려요 */
    private void notifyInvited(long profileId, RequestRow r, long clientId) {
        inbox.ensureMarketItem(profileId, r);
        notifier.toProfile(NotificationType.MARKET_QUOTE, profileId, "나에게 의뢰가 왔어요: " + r.title(), "어떤 일인지 확인해 보세요",
                "/market/requests/" + r.id(), clientId);
    }

    // ── 첨부 ─────────────────────────────────────────────

    @Transactional
    public AttachmentView addAttachment(long requestId, long userId, MultipartFile file) {
        ownRequest(requestId, userId);
        if (file == null || file.isEmpty()) {
            throw bad("올릴 파일을 골라 주세요");
        }
        if (file.getSize() > MAX_ATTACHMENT_BYTES) {
            throw bad("첨부 파일은 50MB 까지 올릴 수 있어요");
        }
        if (requests.attachments(requestId).size() >= MAX_ATTACHMENTS) {
            throw bad("첨부 파일은 " + MAX_ATTACHMENTS + "개까지예요");
        }
        String name = file.getOriginalFilename() == null || file.getOriginalFilename().isBlank()
                ? "첨부 파일" : file.getOriginalFilename();
        if (name.length() > 255) {
            name = name.substring(name.length() - 255);
        }
        StorageService.StoredObject saved;
        try (InputStream in = file.getInputStream()) {
            saved = storage.save(in);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "파일을 저장하지 못했어요. 다시 시도해 주세요");
        }
        long id = requests.insertAttachment(requestId, name, saved.key(), saved.sizeBytes(), file.getContentType());
        return requests.attachments(requestId).stream().filter(a -> a.id() == id).findFirst().orElseThrow();
    }

    @Transactional
    public void deleteAttachment(long attachmentId, long userId) {
        AttachmentRow a = requests.attachment(attachmentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.REQUEST_ATTACHMENT_NOT_FOUND));
        ownRequest(a.requestId(), userId);
        requests.deleteAttachment(attachmentId);
        String key = a.storageKey();
        com.orbit.common.AfterCommit.run(() -> {
            try {
                storage.delete(key);
            } catch (RuntimeException ignored) {
                // 저장소 정리는 실패해도 괜찮아요 (목록에서는 이미 빠졌어요)
            }
        });
    }

    /** 첨부 내려받기. 의뢰를 볼 수 있는 사람만 */
    @Transactional(readOnly = true)
    public Download download(long attachmentId, long userId) {
        AttachmentRow a = requests.attachment(attachmentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.REQUEST_ATTACHMENT_NOT_FOUND));
        RequestRow r = requests.find(a.requestId()).orElseThrow(() -> new BusinessException(ErrorCode.REQUEST_NOT_FOUND));
        requireVisible(r, userId);
        return new Download(a.name(), a.mimeType(), a.sizeBytes(), storage.load(a.storageKey()));
    }

    public record Download(String name, String mimeType, long size, Resource resource) {
    }

    // ── 목록·상세 ─────────────────────────────────────────

    /** userId 가 null 이면 로그인하지 않은 사람: 누구나 볼 수 있는 의뢰만, 의뢰인 이름과 사진은 빼고 */
    @Transactional(readOnly = true)
    public List<RequestSummary> listOpen(Long userId, RequestRepository.OpenFilter f, String sort, int page, int size) {
        int s = Math.clamp(size, 1, 50);
        int p = Math.clamp(page, 0, 10_000); // 아주 큰 page 로 OFFSET 이 넘쳐 음수가 되지 않게
        List<RequestSummary> rows = requests.listOpen(userId == null ? 0 : userId, clean(f), sort, s, p * s);
        return userId == null ? rows.stream().map(RequestSummary::withoutClient).toList() : rows;
    }

    @Transactional(readOnly = true)
    public long countOpen(Long userId, RequestRepository.OpenFilter f) {
        return requests.countOpen(userId == null ? 0 : userId, clean(f));
    }

    /** 분야 이름·검색어 길이 확인 (나머지 거르기 값은 모르는 값이면 무시해요) */
    private RequestRepository.OpenFilter clean(RequestRepository.OpenFilter f) {
        boolean none = ShopDtos.NO_CATEGORY.equals(f.category()); // '기타': 분야를 고르지 않은 의뢰만
        Category c = none ? null : MarketCodes.parse(Category.class, f.category(), "분야");
        String query = f.q() == null || f.q().isBlank() ? null : f.q().strip();
        if (query != null && query.length() > 100) {
            throw bad("검색어는 100자까지예요");
        }
        return new RequestRepository.OpenFilter(none ? ShopDtos.NO_CATEGORY : c == null ? null : c.name(), query, f.budget(), f.due(), f.scope(), f.fresh());
    }

    @Transactional(readOnly = true)
    public List<RequestSummary> listMine(long userId) {
        return requests.listMine(userId);
    }

    @Transactional(readOnly = true)
    public RequestDetail detail(long requestId, long userId) {
        RequestRow r = requests.find(requestId).orElseThrow(() -> new BusinessException(ErrorCode.REQUEST_NOT_FOUND));
        requireVisible(r, userId);
        boolean mine = r.clientId() == userId;
        RequestSummary summary = requests.summary(requestId).orElseThrow();
        List<ApplyOption> applyAs = mine ? List.of() : access.myProfiles(userId).stream()
                .map(p -> applyOption(r, p)).toList();
        Long contractId = mine || applyAs.stream().anyMatch(o -> ApplicationStatus.ACCEPTED.name().equals(o.applicationStatus()))
                ? requests.contractOf(requestId).orElse(null) : null;
        return new RequestDetail(summary, r.description(), r.clientId(), mine, requests.attachments(requestId),
                mine ? requests.invites(requestId) : List.of(), applyAs, contractId);
    }

    /** 볼 수 없는 의뢰면 404 (신고할 때도 써요) */
    @Transactional(readOnly = true)
    public void requireVisible(long requestId, long userId) {
        requireVisible(requests.find(requestId).orElseThrow(() -> new BusinessException(ErrorCode.REQUEST_NOT_FOUND)), userId);
    }

    /** 볼 수 있는지: 의뢰인 / 모집 중인 공개 의뢰 / 지원했거나 초대받은 프로필의 멤버 */
    private void requireVisible(RequestRow r, long userId) {
        if (r.clientId() == userId || requests.isInvolved(r.id(), userId)) {
            return;
        }
        boolean open = RequestStatus.OPEN.name().equals(r.status());
        if (!open || RequestScope.INVITED_ONLY.name().equals(r.scope())) {
            throw new BusinessException(ErrorCode.REQUEST_NOT_FOUND);
        }
    }

    private ApplyOption applyOption(RequestRow r, ProfileBrief p) {
        var existing = requests.findApplication(r.id(), p.id());
        Long appId = existing.map(ApplicationRow::id).orElse(null);
        String appStatus = existing.map(ApplicationRow::status).orElse(null);
        String reason = applyBlocker(r, p.id());
        if (reason == null && existing.isPresent() && !ApplicationStatus.WITHDRAWN.name().equals(appStatus)) {
            reason = "이미 견적을 보냈어요";
        }
        // 결정 전인 내 지원은 조건(금액·기간·단계·메시지)을 바꿀 수 있어요. 의뢰인은 지원 비교에서 바뀐 조건으로 봐요.
        // 모집이 끝났거나 의뢰인이 모집을 마감해도 작업자를 정하기 전까지는 바꿀 수 있어요 (의뢰인이 고르는 중이니까요)
        boolean canEdit = existing.isPresent() && isUndecided(appStatus) && !RequestStatus.AWARDED.name().equals(r.status());
        MyTerms mine = existing.filter(a -> isUndecided(a.status()))
                .map(a -> new MyTerms(a.price(), a.days(), a.revisions(), a.message(), plan.fromJson(a.milestonesJson())))
                .orElse(null);
        return new ApplyOption(p, reason == null, reason, appId, appStatus, canEdit, mine);
    }

    /** 이 프로필로 지원할 수 없는 이유 (없으면 null) */
    private String applyBlocker(RequestRow r, long profileId) {
        if (!RequestStatus.OPEN.name().equals(r.status())) {
            return ErrorCode.REQUEST_NOT_OPEN.message();
        }
        if (recruitEnded(r)) {
            return ErrorCode.REQUEST_RECRUIT_ENDED.message();
        }
        if (access.isProfileMember(profileId, r.clientId())) {
            return ErrorCode.APPLY_OWN_REQUEST.message();
        }
        if (RequestScope.VERIFIED_ONLY.name().equals(r.scope()) && access.verifiedProjects(profileId) == 0) {
            return ErrorCode.APPLY_VERIFIED_ONLY.message();
        }
        if (RequestScope.INVITED_ONLY.name().equals(r.scope()) && !requests.isInvited(r.id(), profileId)) {
            return ErrorCode.APPLY_INVITED_ONLY.message();
        }
        return null;
    }

    /** 마감일을 정하지 않은 의뢰가 알아서 끝나기까지 (다시 모집·더 받기도 같아요) */
    static final int AUTO_RECRUIT_DAYS = 30;
    /** 알아서 끝나기 며칠 전에 의뢰인에게 미리 알릴지 */
    static final int REMIND_DAYS = 3;
    static final int MAX_RECRUIT_DAYS = 60;

    /** 모집 마감일이 지났어요 (그날까지는 지원할 수 있어요). 일거리 찾기에서 내리고 새 지원을 막아요 */
    static boolean recruitEnded(RequestRow r) {
        return r.recruitUntil() != null && r.recruitUntil().isBefore(LocalDate.now());
    }

    /**
     * 모집 기간이 끝난 모집 중 의뢰를 의뢰인에게 한 번 알려요 (정기 검사가 불러요).
     * 모집 마감일을 늘리면 다시 일거리 찾기에 보이고, 새 날짜가 지나면 또 알려요. 알린 개수를 돌려줘요
     */
    /** 의뢰 쓸 때 보는 예산·기간 참고값. 고른 분야 것만 써요. category 가 비었거나 정해진 분야가 아니면 '기타' 예요 */
    @Transactional(readOnly = true)
    public RequestDtos.BudgetHint budgetHint(String category) {
        String cat = category == null || category.isBlank() ? null : category.strip().toUpperCase();
        if (cat != null && !cat.matches("[A-Z_]{1,30}")) {
            cat = null;
        }
        return requests.budgetHint(cat);
    }

    @Transactional
    public int notifyRecruitEnded() {
        int sent = 0;
        for (RequestRow r : requests.recruitEndedToNotify(100)) {
            if (!requests.markRecruitNotified(r.id())) {
                continue;
            }
            int apps = requests.countApplications(r.id());
            notifier.toUsers(NotificationType.MARKET_QUOTE, List.of(r.clientId()), "'" + r.title() + "' 의뢰의 견적 기간이 끝났어요",
                    apps > 0 ? "받은 견적 " + apps + "개 중에서 골라 주세요. 더 받고 싶으면 기간을 늘려 주세요"
                            : "아직 받은 견적이 없어요. 기간을 늘리면 다시 일거리 찾기에 올라가요",
                    "/market/requests/" + r.id(), null);
            sent++;
        }
        return sent;
    }

    /** 마감일을 정하지 않은 의뢰가 알아서 끝나기 3일 전에 한 번 물어봐요 (정기 검사가 불러요). 알린 개수를 돌려줘요 */
    @Transactional
    public int remindRecruitEnding() {
        int sent = 0;
        for (RequestRow r : requests.recruitEndingToRemind(REMIND_DAYS, 100)) {
            if (!requests.markRecruitReminded(r.id())) {
                continue;
            }
            int apps = requests.countApplications(r.id());
            String day = r.recruitUntil().getMonthValue() + "월 " + r.recruitUntil().getDayOfMonth() + "일";
            notifier.toUsers(NotificationType.MARKET_QUOTE, List.of(r.clientId()), "아직 전문가를 찾고 있나요?",
                    "'" + r.title() + "' 의뢰는 " + day + "까지만 견적을 받아요. "
                            + (apps > 0 ? "받은 견적 " + apps + "개 중에서 고르거나 30일 더 받을 수 있어요" : "30일 더 받을 수 있어요"),
                    "/market/requests/" + r.id(), null);
            sent++;
        }
        return sent;
    }

    // ── 초대 대상 찾기 ────────────────────────────────────

    @Transactional(readOnly = true)
    public List<InviteCandidate> searchProfiles(long userId, String q) {
        return requests.searchProfiles(q, 20).stream()
                .filter(c -> !access.isProfileMember(c.profile().id(), userId))
                .toList();
    }

    // ── 지원 ─────────────────────────────────────────────

    @Transactional
    public ApplicationView apply(long requestId, long userId, ApplicationForm form) {
        RequestRow r = requests.findForUpdate(requestId)
                .orElseThrow(() -> new BusinessException(ErrorCode.REQUEST_NOT_FOUND));
        requireVisible(r, userId);
        long profileId = form.profileId();
        access.requireProfileMember(profileId, userId);
        List<Step> steps = plan.normalize(form.milestones());
        String json = plan.toJson(steps);
        String message = form.message() == null || form.message().isBlank() ? null : form.message().trim();

        var existing = requests.findApplication(requestId, profileId);
        long appId;
        String who = access.profile(profileId).map(ProfileBrief::name).orElse("전문가");
        if (existing.isPresent() && isUndecided(existing.get().status())) {
            // 이미 지원했고 결정 전이면 조건만 바꿔요 (지원 조건 바꾸기). 모집이 끝났어도 작업자를 정하기 전이면 돼요
            if (RequestStatus.AWARDED.name().equals(r.status())) {
                throw new BusinessException(ErrorCode.REQUEST_NOT_OPEN, "이미 전문가를 고른 의뢰예요");
            }
            appId = existing.get().id();
            requests.updateTerms(appId, userId, form.price(), form.days(), form.revisions(), message, json);
            inbox.ensureMarketItem(profileId, r);
            inbox.markSeenForRequest(profileId, requestId); // 내가 지원한 건 새 의뢰 숫자에 넣지 않아요
            notifier.toUsers(NotificationType.MARKET_QUOTE, List.of(r.clientId()), "'" + r.title() + "' 의뢰에 " + who + " 님이 견적을 고쳤어요",
                    String.format("%,d", form.price()) + "원 · " + form.days() + "일", "/market/requests/" + requestId + "/applications", userId);
            return requests.applications(requestId, r.clientId()).stream().filter(a -> a.id() == appId).findFirst()
                    .orElseThrow(() -> new BusinessException(ErrorCode.REQUEST_NOT_FOUND));
        }
        if (!RequestStatus.OPEN.name().equals(r.status())) {
            throw new BusinessException(ErrorCode.REQUEST_NOT_OPEN);
        }
        if (recruitEnded(r)) {
            throw new BusinessException(ErrorCode.REQUEST_RECRUIT_ENDED);
        }
        if (access.isProfileMember(profileId, r.clientId())) {
            throw new BusinessException(ErrorCode.APPLY_OWN_REQUEST);
        }
        if (RequestScope.VERIFIED_ONLY.name().equals(r.scope()) && access.verifiedProjects(profileId) == 0) {
            throw new BusinessException(ErrorCode.APPLY_VERIFIED_ONLY);
        }
        if (RequestScope.INVITED_ONLY.name().equals(r.scope()) && !requests.isInvited(requestId, profileId)) {
            throw new BusinessException(ErrorCode.APPLY_INVITED_ONLY);
        }
        if (existing.isPresent()) {
            if (!ApplicationStatus.WITHDRAWN.name().equals(existing.get().status())) {
                throw new BusinessException(ErrorCode.ALREADY_APPLIED);
            }
            appId = existing.get().id();
            requests.reapply(appId, userId, form.price(), form.days(), form.revisions(), message, json);
        } else {
            try {
                appId = requests.insertApplication(requestId, profileId, userId, form.price(), form.days(),
                        form.revisions(), message, json);
            } catch (org.springframework.dao.DuplicateKeyException e) {
                throw new BusinessException(ErrorCode.ALREADY_APPLIED); // 같은 순간에 두 번 누른 경우
            }
        }
        inbox.ensureMarketItem(profileId, r);
        inbox.markSeenForRequest(profileId, requestId); // 내가 지원한 건 새 의뢰 숫자에 넣지 않아요
        notifier.toUsers(NotificationType.MARKET_QUOTE, List.of(r.clientId()), "'" + r.title() + "' 의뢰에 " + who + " 님이 견적을 보냈어요",
                String.format("%,d", form.price()) + "원 · " + form.days() + "일", "/market/requests/" + requestId + "/applications", userId);
        return requests.applications(requestId, r.clientId()).stream().filter(a -> a.id() == appId).findFirst()
                .orElseThrow();
    }

    /** 지원 취소 (대기·보류일 때만) */
    @Transactional
    public void withdraw(long applicationId, long userId) {
        ApplicationRow a = requests.findApplication(applicationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.APPLICATION_NOT_FOUND));
        if (!access.isProfileMember(a.profileId(), userId)) {
            throw new BusinessException(ErrorCode.APPLICATION_NOT_FOUND);
        }
        // '이 팀으로 결정' 과 겹치면 끝날 때까지 기다렸다가 지원을 다시 읽어요
        requests.findForUpdate(a.requestId());
        a = requests.findApplication(applicationId).orElseThrow();
        if (!isUndecided(a.status())) {
            throw new BusinessException(ErrorCode.APPLICATION_DECIDED);
        }
        requests.setApplicationStatus(applicationId, ApplicationStatus.WITHDRAWN.name());
    }

    @Transactional(readOnly = true)
    public List<MyApplication> myApplications(long userId) {
        return requests.myApplications(userId);
    }

    // ── 의뢰인: 지원 팀 비교 · 결정 ──────────────────────
    // (보류 기능은 뺐어요. 예전에 보류해 둔 ON_HOLD 지원은 대기와 똑같이 다뤄요)

    @Transactional(readOnly = true)
    public List<ApplicationView> applications(long requestId, long userId) {
        RequestRow r = ownRequest(requestId, userId);
        return requests.applications(r.id(), userId);
    }

    /**
     * 이 팀으로 결정. 한 트랜잭션으로 묶어서 중간에 실패하면 전부 되돌려요.
     * 계약(계약금 대기) 만들기 → 의뢰 AWARDED → 고른 지원 ACCEPTED → 나머지 REJECTED.
     */
    @Transactional
    public ContractStarted accept(long applicationId, long userId) {
        ApplicationRow found = requests.findApplication(applicationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.APPLICATION_NOT_FOUND));
        // 의뢰를 먼저 잠그고 지원을 다시 읽어요 (두 번 눌러도 계약이 두 개 생기지 않게)
        RequestRow r = requests.findForUpdate(found.requestId())
                .orElseThrow(() -> new BusinessException(ErrorCode.REQUEST_NOT_FOUND));
        if (r.clientId() != userId) {
            throw new BusinessException(ErrorCode.APPLICATION_NOT_FOUND);
        }
        ApplicationRow a = requests.findApplication(applicationId).orElseThrow();
        if (RequestStatus.AWARDED.name().equals(r.status())) {
            throw new BusinessException(ErrorCode.REQUEST_NOT_OPEN, "이미 전문가를 고른 의뢰예요");
        }
        if (!isUndecided(a.status())) {
            throw new BusinessException(ErrorCode.APPLICATION_DECIDED);
        }
        return award(r, a, null, userId);
    }

    /**
     * 마켓 의뢰 대화방에서 보낸 견적을 의뢰인이 수락했을 때 (지원 조건 바꾸기가 생기기 전에 보낸 견적).
     * 견적 조건을 이 팀의 지원서에 옮겨 적고(없으면 지원서를 만들어요) '이 팀으로 결정' 과 똑같이 처리해요:
     * 의뢰 AWARDED, 다른 지원 REJECTED·알림, 계약금 전에 취소되면 의뢰가 되돌아가요.
     */
    @Transactional
    public ContractStarted awardFromQuote(long requestId, long clientId, long profileId, Long workerId, long quoteId,
                                          int price, int days, int revisions, String milestonesJson) {
        RequestRow r = requests.findForUpdate(requestId)
                .orElseThrow(() -> new BusinessException(ErrorCode.REQUEST_NOT_FOUND));
        if (r.clientId() != clientId) {
            throw new BusinessException(ErrorCode.QUOTE_NOT_FOUND);
        }
        if (RequestStatus.AWARDED.name().equals(r.status())) {
            throw new BusinessException(ErrorCode.REQUEST_NOT_OPEN, "이미 전문가를 고른 의뢰예요");
        }
        var existing = requests.findApplication(requestId, profileId);
        long appId;
        if (existing.isPresent()) {
            appId = existing.get().id();
            if (isUndecided(existing.get().status())) {
                requests.updateTerms(appId, workerId, price, days, revisions, existing.get().message(), milestonesJson);
            } else {
                requests.reapply(appId, workerId, price, days, revisions, existing.get().message(), milestonesJson);
            }
        } else {
            appId = requests.insertApplication(requestId, profileId, workerId, price, days, revisions, null, milestonesJson);
        }
        return award(r, requests.findApplication(appId).orElseThrow(), quoteId, clientId);
    }

    /** 계약(계약금 대기) 만들기 → 의뢰 AWARDED → 고른 지원 ACCEPTED → 나머지 REJECTED. 의뢰는 잠근 채로 불러요 */
    private ContractStarted award(RequestRow r, ApplicationRow a, Long quoteId, long userId) {
        requireNotStopped(r.id());
        List<Step> steps = plan.fromJson(a.milestonesJson());
        ContractStarted started = contracts.start(new ContractDraft(
                Source.REQUEST, r.clientId(), a.profileId(), r.title(), a.price(), a.revisions(),
                plan.toDrafts(steps, LocalDate.now()), null, r.id(), a.id(), quoteId, List.of()));

        requests.setStatus(r.id(), RequestStatus.AWARDED.name());
        requests.setApplicationStatus(a.id(), ApplicationStatus.ACCEPTED.name());
        List<Long> rejected = requests.rejectOthers(r.id(), a.id());
        inbox.markForRequest(a.profileId(), r.id(), "ACCEPTED");
        for (Long pid : rejected) {
            inbox.markForRequest(pid, r.id(), "ARCHIVED");
            notifier.toProfile(NotificationType.MARKET_QUOTE, pid, "'" + r.title() + "' 의뢰는 다른 전문가가 선택됐어요", "견적을 보내 주셔서 고마워요",
                    "/market/requests/" + r.id(), userId);
        }
        notifier.toProfile(NotificationType.MARKET, a.profileId(), "'" + r.title() + "' 의뢰의 전문가로 선택됐어요!",
                "의뢰인이 결제하면 외주가 시작돼요. 외주 화면에서 진행을 볼 수 있어요", "/contracts/" + started.contractId(), userId);
        return started;
    }

    // ── 도움 ─────────────────────────────────────────────

    private RequestRow ownRequest(long requestId, long userId) {
        RequestRow r = requests.find(requestId).orElseThrow(() -> new BusinessException(ErrorCode.REQUEST_NOT_FOUND));
        if (r.clientId() != userId) {
            // 볼 수 있는 의뢰면 403, 아니면 있는지도 알려 주지 않아요
            requireVisible(r, userId);
            throw new BusinessException(ErrorCode.REQUEST_OWNER_ONLY);
        }
        return r;
    }

    /** 의뢰를 잠그고 확인해요. 결정·마감·삭제가 동시에 들어와도 차례로 처리돼요 */
    private RequestRow ownRequestForUpdate(long requestId, long userId) {
        requests.findForUpdate(requestId);
        return ownRequest(requestId, userId);
    }

    /** 관리자가 멈춘 의뢰는 다시 열거나 전문가를 고를 수 없어요 */
    private void requireNotStopped(long requestId) {
        if (adminActions.stopped(MarketAdminActions.Target.REQUEST, requestId)) {
            throw new BusinessException(ErrorCode.REQUEST_NOT_OPEN, "관리자가 멈춘 의뢰예요. 알림에서 이유를 확인해 주세요");
        }
    }

    private static boolean isUndecided(String status) {
        return ApplicationStatus.PENDING.name().equals(status) || ApplicationStatus.ON_HOLD.name().equals(status);
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }
}
