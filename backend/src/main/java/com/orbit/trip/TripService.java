package com.orbit.trip;

import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.AfterCommit;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.team.TeamMenus;
import com.orbit.weather.WeatherRegion;

/**
 * 여행 템플릿 (팀 하나 = 여행 하나, 국내).
 * <ul>
 *   <li>여행 정보·대표 사진은 팀장·관리자만 바꿔요. 일정·경비·준비물은 팀원 누구나</li>
 *   <li>여행 팀(template = TRAVEL)에서만 쓸 수 있어요</li>
 *   <li>DB 에 trip_* 표가 없으면(마이그레이션 전) 여행 기능만 꺼지고 나머지는 그대로 돌아가요</li>
 * </ul>
 */
@Service
public class TripService {

    static final String NOT_READY = "서버 DB 에 여행 표가 아직 없어요. 담당자가 여행 템플릿 마이그레이션을 적용하면 쓸 수 있어요.";
    static final String NOT_TRAVEL = "여행 팀에서만 쓸 수 있는 기능이에요.";
    static final String COVER_PREFIX = "/api/trip/covers/";
    static final long MAX_COVER_BYTES = 5L * 1024 * 1024;
    static final int MAX_TRIP_DAYS = 60;
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int UPCOMING_LIMIT = 5;

    private final TripRepository repo;
    private final PlaceRepository places;
    private final TeamLookup team;
    private final StorageService storage;
    private final Clock clock;

    public TripService(TripRepository repo, PlaceRepository places, TeamLookup team, StorageService storage,
                       Clock clock) {
        this.repo = repo;
        this.places = places;
        this.team = team;
        this.storage = storage;
        this.clock = clock;
    }

    // ── 여행 정보 ─────────────────────────────────────

    @Transactional
    public TripDtos.Info info(long teamId, long userId) {
        requireTravel(teamId, userId);
        return toInfo(repo.info(teamId), team.canManage(teamId, userId));
    }

    @Transactional
    public TripDtos.Info updateInfo(long teamId, long userId, TripDtos.InfoRequest req) {
        requireTravel(teamId, userId);
        requireManager(teamId, userId);
        String region = null;
        if (req.regionCode() != null && !req.regionCode().isBlank()) {
            region = WeatherRegion.find(req.regionCode())
                    .orElseThrow(() -> bad("모르는 지역이에요: " + req.regionCode())).name();
        }
        LocalDate start = req.startDate();
        LocalDate end = req.endDate();
        if (start == null && end != null) {
            throw bad("떠나는 날도 정해 주세요");
        }
        if (start != null && end != null) {
            if (end.isBefore(start)) {
                throw bad("돌아오는 날은 떠나는 날과 같거나 뒤여야 해요");
            }
            if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_TRIP_DAYS) {
                throw bad("여행 기간은 " + MAX_TRIP_DAYS + "일까지 정할 수 있어요");
            }
        }
        String destination = req.destination() == null || req.destination().isBlank() ? null : req.destination().strip();
        repo.info(teamId);
        // 예산을 안 보내면 그대로 둬요 (예산 칸이 없는 화면에서 저장할 때 0 원이 되지 않게)
        repo.updateInfo(teamId, destination, region, start, end, req.budget());
        return toInfo(repo.info(teamId), true);
    }

    /** 날씨 카드에서 지역만 바꾸기 (팀장·관리자). 화면이 들고 있던 옛 날짜·예산으로 덮지 않아요 */
    @Transactional
    public TripDtos.Info updateRegion(long teamId, long userId, TripDtos.RegionRequest req) {
        requireTravel(teamId, userId);
        requireManager(teamId, userId);
        String region = WeatherRegion.find(req.regionCode())
                .orElseThrow(() -> bad("모르는 지역이에요: " + req.regionCode())).name();
        repo.info(teamId);
        repo.updateRegion(teamId, region, req.destination());
        return toInfo(repo.info(teamId), true);
    }

    /** 대표 사진 올리기 (팀장·관리자). PNG·JPG·WEBP, 5MB 까지. 이전 사진은 commit 뒤에 지워요 */
    @Transactional
    public TripDtos.CoverResponse uploadCover(long teamId, long userId, MultipartFile file) {
        requireTravel(teamId, userId);
        requireManager(teamId, userId);
        if (file == null || file.isEmpty()) {
            throw bad("올릴 사진을 골라 주세요");
        }
        if (file.getSize() > MAX_COVER_BYTES) {
            throw bad("사진은 5MB 까지 올릴 수 있어요");
        }
        String mime;
        try (InputStream in = file.getInputStream()) {
            mime = sniff(in.readNBytes(12));
        } catch (IOException e) {
            throw bad("사진을 읽지 못했어요. 다시 시도해 주세요");
        }
        if (mime == null) {
            throw bad("PNG·JPG·WEBP 사진만 올릴 수 있어요");
        }
        StorageService.StoredObject saved;
        try (InputStream in = file.getInputStream()) {
            saved = storage.save(in);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "사진을 저장하지 못했어요. 다시 시도해 주세요");
        }
        AfterCommit.onRollback(() -> storage.deleteQuietly(saved.key()));
        // 파일을 다 저장한 뒤에 잠가요. 동시에 바꿔도 앞 사람의 사진이 "이전 사진"으로 읽혀서 지워져요
        String old = repo.lockCover(teamId);
        // 올리는 동안 팀에서 빠졌거나 권한이 바뀌었을 수 있어요
        requireManager(teamId, userId);
        String token = newToken();
        repo.updateCover(teamId, token, saved.key(), mime);
        if (old != null) {
            AfterCommit.run(() -> storage.deleteQuietly(old));
        }
        return new TripDtos.CoverResponse(COVER_PREFIX + token);
    }

    @Transactional
    public void deleteCover(long teamId, long userId) {
        requireTravel(teamId, userId);
        requireManager(teamId, userId);
        String old = repo.lockCover(teamId);
        repo.updateCover(teamId, null, null, null);
        if (old != null) {
            AfterCommit.run(() -> storage.deleteQuietly(old));
        }
    }

    /** 대표 사진 보기. 주소의 token 은 무작위 32글자라 짐작할 수 없어요 (img 태그는 출입증을 못 보내서 로그인 없이 보여요) */
    @Transactional(readOnly = true)
    public TripRepository.Cover cover(String token) {
        if (!repo.ready() || token == null || !token.matches("[0-9a-f]{32}")) {
            throw ApiException.notFound("사진");
        }
        return repo.cover(token).orElseThrow(() -> ApiException.notFound("사진"));
    }

    public Resource load(TripRepository.Cover cover) {
        return storage.load(cover.storageKey());
    }

    // ── 일정 ───────────────────────────────────────

    /** 일정 목록. 자동 완료가 켜져 있으면 끝난 일정을 먼저 완료로 바꿔요 (화면은 켜 둔 동안 1분마다 다시 불러요) */
    @Transactional
    public List<TripDtos.ScheduleItem> schedule(long teamId, long userId) {
        requireTravel(teamId, userId);
        autoComplete(teamId);
        return repo.schedule(teamId);
    }

    /** 자동 완료 켜기·끄기 (팀장·관리자). 켜면 바로 한 번 적용해요 */
    @Transactional
    public TripDtos.Info setAutoDone(long teamId, long userId, boolean enabled) {
        requireTravel(teamId, userId);
        requireManager(teamId, userId);
        requireV2();
        repo.info(teamId);
        repo.setAutoDone(teamId, enabled);
        autoComplete(teamId);
        return toInfo(repo.info(teamId), true);
    }

    /** 한국 시간 지금 기준으로 끝난 일정을 완료로 (자동 완료가 꺼진 팀은 SQL 에서 걸러져요) */
    private void autoComplete(long teamId) {
        java.time.LocalDateTime now = java.time.LocalDateTime.now(clock.withZone(KST)).withSecond(0).withNano(0);
        repo.autoComplete(teamId, now.toLocalDate(), now);
    }

    @Transactional
    public TripDtos.ScheduleItem addSchedule(long teamId, long userId, TripDtos.ScheduleRequest req) {
        requireTravel(teamId, userId);
        return insertSchedule(teamId, userId, req);
    }

    /** 숙소 체크인·체크아웃을 한 번에 넣어요. 하나라도 안 되면 둘 다 넣지 않아요 */
    @Transactional
    public List<TripDtos.ScheduleItem> addStay(long teamId, long userId, TripDtos.StayRequest req) {
        requireTravel(teamId, userId);
        TripDtos.ScheduleRequest in = req.checkIn();
        TripDtos.ScheduleRequest out = req.checkOut();
        if (!"CHECK_IN".equals(in.kind()) || !"CHECK_OUT".equals(out.kind())) {
            throw bad("숙소 체크인과 체크아웃을 함께 보내 주세요");
        }
        if (out.day().isBefore(in.day()) || (out.day().equals(in.day()) && in.startTime() != null
                && out.startTime() != null && !out.startTime().isAfter(in.startTime()))) {
            throw bad("체크아웃은 체크인보다 뒤여야 해요");
        }
        return List.of(insertSchedule(teamId, userId, in), insertSchedule(teamId, userId, out));
    }

    private TripDtos.ScheduleItem insertSchedule(long teamId, long userId, TripDtos.ScheduleRequest req) {
        validatePlace(req);
        String kind = checkSchedule(teamId, null, req);
        TripDtos.ScheduleRequest saved = savePlace(teamId, userId, req);
        long id = repo.insertSchedule(teamId, userId, saved, kind);
        // 일정에 넣은 곳은 "가고 싶은 곳" 에서 빠져요 (지도에는 남아요). 칸이 없는 DB 에서는 장소가 지워지니 그대로 둬요
        if (saved.placeId() != null && places.favoriteReady()) {
            places.unfavorite(teamId, saved.placeId());
        }
        return repo.scheduleItem(teamId, id).orElseThrow();
    }

    @Transactional
    public TripDtos.ScheduleItem updateSchedule(long teamId, long userId, long id, TripDtos.ScheduleRequest req) {
        requireTravel(teamId, userId);
        repo.lockScheduleItem(teamId, id);
        TripDtos.ScheduleItem before = repo.scheduleItem(teamId, id)
                .orElseThrow(() -> ApiException.notFound("일정"));
        return saveSchedule(teamId, userId, before, req);
    }

    static final Set<String> SCHEDULE_FIELDS = Set.of("day", "startTime", "durationMinutes", "title", "place", "kind", "memo");

    /** 바뀐 칸만 고쳐요. 나머지는 지금 저장된 값 그대로라서, 그 사이 팀원이 바꾼 것을 되돌리지 않아요 */
    @Transactional
    public TripDtos.ScheduleItem patchSchedule(long teamId, long userId, long id, TripDtos.SchedulePatch patch) {
        requireTravel(teamId, userId);
        Set<String> changed = patch.changed();
        if (!SCHEDULE_FIELDS.containsAll(changed)) {
            throw bad("모르는 칸이 있어요");
        }
        repo.lockScheduleItem(teamId, id);
        TripDtos.ScheduleItem before = repo.scheduleItem(teamId, id)
                .orElseThrow(() -> ApiException.notFound("일정"));
        if (changed.isEmpty()) {
            return before;
        }
        return saveSchedule(teamId, userId, before, merge(before, changed, patch.value()));
    }

    static TripDtos.ScheduleRequest merge(TripDtos.ScheduleItem before, Set<String> changed,
                                          TripDtos.ScheduleRequest v) {
        boolean place = changed.contains("place");
        boolean kind = changed.contains("kind");
        return new TripDtos.ScheduleRequest(
                changed.contains("day") ? v.day() : before.day(),
                changed.contains("startTime") ? v.startTime() : before.startTime(),
                changed.contains("durationMinutes") ? v.durationMinutes() : before.durationMinutes(),
                changed.contains("title") ? v.title() : before.title(),
                place ? v.placeName() : before.placeName(),
                place ? v.placeId() : before.placeId(),
                kind ? v.kind() : before.kind(),
                changed.contains("memo") ? v.memo() : before.memo(),
                kind ? v.kindLabel() : before.kindLabel(),
                place ? v.place() : null);
    }

    private TripDtos.ScheduleItem saveSchedule(long teamId, long userId, TripDtos.ScheduleItem before,
                                               TripDtos.ScheduleRequest req) {
        validatePlace(req);
        String kind = checkSchedule(teamId, before, req);
        repo.updateSchedule(teamId, before.id(), savePlace(teamId, userId, req), kind,
                !before.day().equals(req.day()));
        return repo.scheduleItem(teamId, before.id()).orElseThrow(() -> ApiException.notFound("일정"));
    }

    @Transactional
    public TripDtos.ScheduleItem setScheduleDone(long teamId, long userId, long id, boolean done) {
        requireTravel(teamId, userId);
        repo.scheduleItem(teamId, id).orElseThrow(() -> ApiException.notFound("일정"));
        repo.setScheduleDone(teamId, id, done);
        return repo.scheduleItem(teamId, id).orElseThrow(() -> ApiException.notFound("일정"));
    }

    @Transactional
    public void deleteSchedule(long teamId, long userId, long id) {
        requireTravel(teamId, userId);
        repo.scheduleItem(teamId, id).orElseThrow(() -> ApiException.notFound("일정"));
        repo.deleteSchedule(teamId, id);
    }

    /** 같은 날짜 안에서 순서 바꾸기. 그 날짜의 일정을 빠짐없이 한 번씩 보내야 해요 (그 사이 누가 바꿨으면 다시 받아요) */
    @Transactional
    public List<TripDtos.ScheduleItem> reorder(long teamId, long userId, TripDtos.OrderRequest req) {
        requireTravel(teamId, userId);
        List<Long> current = repo.scheduleIdsOfDay(teamId, req.day());
        if (req.ids().size() != current.size() || !new HashSet<>(req.ids()).equals(new HashSet<>(current))) {
            throw ApiException.conflict("그 사이에 일정이 바뀌었어요. 새로 불러온 뒤 다시 옮겨 주세요.");
        }
        for (int i = 0; i < req.ids().size(); i++) {
            repo.setSchedulePosition(teamId, req.ids().get(i), i + 1);
        }
        return repo.schedule(teamId);
    }

    /**
     * before: 고치기 전 일정 (새 일정이면 null). 날짜·시간을 그대로 두는 수정(메모·이름 등)은 겹침을 보지 않아요.
     * 예전에 겹쳐 넣은 일정에도 메모를 쓸 수 있게요
     */
    private String checkSchedule(long teamId, TripDtos.ScheduleItem before, TripDtos.ScheduleRequest req) {
        // 장소를 함께 보냈으면 placeId 는 쓰지 않아요
        if (req.place() == null && req.placeId() != null
                && (before == null || !req.placeId().equals(before.placeId())) && !repo.placeExists(teamId, req.placeId())) {
            throw bad("저장한 장소에서 찾을 수 없어요");
        }
        String kind = TripCodes.requireKind(req.kind());
        if (before == null || !before.day().equals(req.day())) {
            checkPeriod(teamId, req.day());
        }
        boolean sameTime = before != null && before.day().equals(req.day()) && kind.equals(before.kind())
                && Objects.equals(before.startTime(), req.startTime())
                && Objects.equals(before.durationMinutes(), req.durationMinutes());
        if (!sameTime && checksOverlap(kind, req.startTime())) {
            repo.lockScheduleDay(teamId, req.day());
            TripDtos.ScheduleItem clash = firstOverlap(repo.scheduleOfDay(teamId, req.day()),
                    before == null ? null : before.id(),
                    req.startTime(), req.durationMinutes());
            if (clash != null) {
                throw ApiException.conflict(overlapMessage(req.startTime(), req.durationMinutes(), clash));
            }
        }
        return kind;
    }

    /** 새 일정과 날짜를 옮기는 일정은 여행 기간 안이어야 해요. 기간을 줄여서 밖에 남은 일정은 그대로 고칠 수 있어요 */
    private void checkPeriod(long teamId, LocalDate day) {
        TripRepository.InfoRow info = repo.info(teamId);
        if (info.startDate() == null) {
            return;
        }
        LocalDate end = info.endDate() == null ? info.startDate() : info.endDate();
        if (day.isBefore(info.startDate()) || day.isAfter(end)) {
            throw bad("여행 기간(%d월 %d일~%d월 %d일) 안의 날짜를 골라 주세요".formatted(info.startDate().getMonthValue(),
                    info.startDate().getDayOfMonth(), end.getMonthValue(), end.getDayOfMonth()));
        }
    }

    private static void validatePlace(TripDtos.ScheduleRequest req) {
        if (req.place() != null) {
            PlaceService.validate(req.place());
        }
    }

    /** 함께 보낸 장소를 저장하고 일정에 연결해요 (즐겨찾기에는 넣지 않아요). 겹침 검사를 통과한 뒤에 불러요 */
    private TripDtos.ScheduleRequest savePlace(long teamId, long userId, TripDtos.ScheduleRequest req) {
        return req.place() == null ? req : req.withPlaceId(places.saveForSchedule(teamId, userId, req.place()));
    }

    // ── 일정 시간 겹침 (화면 tripCodes.js 의 findOverlap 과 같은 규칙) ──
    //  · 시간이 없는 일정, 체크인·체크아웃은 검사하지 않아요 (다른 일정 사이에 끼는 짧은 일이라서)
    //  · 둘 다 소요 시간이 있으면 [시작, 끝) 구간이 조금이라도 겹칠 때. 끝나는 시각에 시작하는 건 괜찮아요
    //  · 한쪽이라도 소요 시간이 없으면 시작 시간이 같을 때만
    //  · 자정을 넘기는 일정은 그날 24:00 까지만 봐요

    static boolean checksOverlap(String kind, LocalTime start) {
        return start != null && "NORMAL".equals(kind);
    }

    static TripDtos.ScheduleItem firstOverlap(List<TripDtos.ScheduleItem> sameDay, Long selfId,
                                              LocalTime start, Integer duration) {
        for (TripDtos.ScheduleItem other : sameDay) {
            if ((selfId != null && other.id() == selfId) || !checksOverlap(other.kind(), other.startTime())) {
                continue;
            }
            if (overlaps(start, duration, other.startTime(), other.durationMinutes())) {
                return other;
            }
        }
        return null;
    }

    static boolean overlaps(LocalTime aStart, Integer aDuration, LocalTime bStart, Integer bDuration) {
        int a = aStart.toSecondOfDay() / 60;
        int b = bStart.toSecondOfDay() / 60;
        if (aDuration == null || aDuration <= 0 || bDuration == null || bDuration <= 0) {
            return a == b;
        }
        int aEnd = Math.min(a + aDuration, 24 * 60);
        int bEnd = Math.min(b + bDuration, 24 * 60);
        return a < bEnd && b < aEnd;
    }

    static String overlapMessage(LocalTime start, Integer duration, TripDtos.ScheduleItem clash) {
        return "이 시간(%s)은 '%s'(%s) 일정과 겹쳐요. 시간을 바꾸거나 한 일정으로 합쳐 주세요."
                .formatted(range(start, duration), clash.title(), range(clash.startTime(), clash.durationMinutes()));
    }

    /** 08:00~13:00 (소요 시간이 없으면 08:00). 자정을 넘기면 끝은 다음 날 시각이에요 */
    private static String range(LocalTime start, Integer duration) {
        String from = "%02d:%02d".formatted(start.getHour(), start.getMinute());
        if (duration == null || duration <= 0) {
            return from;
        }
        LocalTime end = start.plusMinutes(duration);
        return from + "~" + "%02d:%02d".formatted(end.getHour(), end.getMinute());
    }

    // ── 경비 ───────────────────────────────────────

    @Transactional
    public TripDtos.Expenses expenses(long teamId, long userId) {
        requireTravel(teamId, userId);
        Map<Long, UserBrief> names = memberMap(teamId);
        List<TripDtos.Expense> items = repo.expenses(teamId).stream()
                .map(e -> new TripDtos.Expense(e.id(), e.spentOn(), e.category(), e.title(), e.amount(), e.paidBy(),
                        e.paidBy() == null ? null : nameOf(teamId, names, e.paidBy()), e.memo()))
                .toList();
        return new TripDtos.Expenses(items, summarize(repo.info(teamId).budget(), items));
    }

    @Transactional
    public TripDtos.Expenses addExpense(long teamId, long userId, TripDtos.ExpenseRequest req) {
        requireTravel(teamId, userId);
        checkExpense(teamId, req, null);
        repo.insertExpense(teamId, userId, req);
        return expenses(teamId, userId);
    }

    @Transactional
    public TripDtos.Expenses updateExpense(long teamId, long userId, long id, TripDtos.ExpenseRequest req) {
        requireTravel(teamId, userId);
        if (req.before() != null) {
            TripDtos.Expense now = repo.lockExpense(teamId, id).orElseThrow(() -> ApiException.notFound("지출"));
            TripDtos.ExpenseBefore b = req.before();
            if (!Objects.equals(b.spentOn(), now.spentOn()) || !Objects.equals(b.category(), now.category())
                    || !sameText(b.title(), now.title()) || !Objects.equals(b.amount(), now.amount())
                    || !Objects.equals(b.paidBy(), now.paidBy()) || !sameText(b.memo(), now.memo())) {
                throw ApiException.conflict(EDITED_BY_OTHER);
            }
        }
        Long paidBy = repo.expensePaidBy(teamId, id).orElseThrow(() -> ApiException.notFound("지출")).orElse(null);
        // 낸 사람을 그대로 두면 나간 팀원이어도 나머지 내용은 고칠 수 있어요
        checkExpense(teamId, req, paidBy);
        repo.updateExpense(teamId, id, req);
        return expenses(teamId, userId);
    }

    @Transactional
    public TripDtos.Expenses deleteExpense(long teamId, long userId, long id) {
        requireTravel(teamId, userId);
        if (!repo.expenseExists(teamId, id)) {
            throw ApiException.notFound("지출");
        }
        repo.deleteExpense(teamId, id);
        return expenses(teamId, userId);
    }

    static final String EDITED_BY_OTHER = "그 사이에 다른 사람이 먼저 고쳤어요. 창을 닫고 바뀐 내용을 확인한 뒤 다시 고쳐 주세요.";

    /** 빈칸과 null 은 같은 값으로 봐요 */
    private static boolean sameText(String a, String b) {
        return (a == null ? "" : a.strip()).equals(b == null ? "" : b.strip());
    }

    /** keepPaidBy: 고치기 전 낸 사람. 같은 값이면 팀원인지 다시 보지 않아요 */
    private void checkExpense(long teamId, TripDtos.ExpenseRequest req, Long keepPaidBy) {
        TripCodes.requireExpense(req.category());
        if (req.paidBy() != null && !req.paidBy().equals(keepPaidBy) && !team.isMember(teamId, req.paidBy())) {
            throw bad("낸 사람은 팀원 중에서 골라 주세요");
        }
    }

    // ── 예상 경비 ──────────────────────────────────

    static final String ESTIMATE_NOT_READY = "예상 경비는 DB 업데이트(V67 마이그레이션) 뒤에 쓸 수 있어요. 팀장에게 알려 주세요.";

    /** 예상 경비 목록과 합계. 표(V67)가 없으면 ready=false 와 빈 목록 */
    @Transactional
    public TripDtos.Estimates estimates(long teamId, long userId) {
        requireTravel(teamId, userId);
        long budget = repo.info(teamId).budget();
        long spent = repo.spent(teamId);
        if (!repo.estimatesReady()) {
            return new TripDtos.Estimates(false, List.of(), budget, 0, budget, spent, summarizeEstimates(List.of()));
        }
        List<TripDtos.Estimate> items = repo.estimates(teamId);
        long total = items.stream().mapToLong(TripDtos.Estimate::amount).sum();
        return new TripDtos.Estimates(true, items, budget, total, budget - total, spent, summarizeEstimates(items));
    }

    @Transactional
    public TripDtos.Estimates addEstimate(long teamId, long userId, TripDtos.EstimateRequest req) {
        requireTravel(teamId, userId);
        requireEstimates();
        TripCodes.requireExpense(req.category());
        repo.insertEstimate(teamId, userId, req);
        return estimates(teamId, userId);
    }

    @Transactional
    public TripDtos.Estimates updateEstimate(long teamId, long userId, long id, TripDtos.EstimateRequest req) {
        requireTravel(teamId, userId);
        requireEstimates();
        if (!repo.estimateExists(teamId, id)) {
            throw ApiException.notFound("예상 경비");
        }
        if (req.before() != null) {
            TripDtos.Estimate now = repo.lockEstimate(teamId, id).orElseThrow(() -> ApiException.notFound("예상 경비"));
            TripDtos.EstimateBefore b = req.before();
            if (!Objects.equals(b.category(), now.category()) || !sameText(b.title(), now.title())
                    || !Objects.equals(b.amount(), now.amount()) || !sameText(b.memo(), now.memo())) {
                throw ApiException.conflict(EDITED_BY_OTHER);
            }
        }
        TripCodes.requireExpense(req.category());
        repo.updateEstimate(teamId, id, req);
        return estimates(teamId, userId);
    }

    @Transactional
    public TripDtos.Estimates deleteEstimate(long teamId, long userId, long id) {
        requireTravel(teamId, userId);
        requireEstimates();
        if (!repo.estimateExists(teamId, id)) {
            throw ApiException.notFound("예상 경비");
        }
        repo.deleteEstimate(teamId, id);
        return estimates(teamId, userId);
    }

    private void requireEstimates() {
        if (!repo.estimatesReady()) {
            throw ApiException.conflict(ESTIMATE_NOT_READY);
        }
    }

    /** 항목별 예상 합계 (항목 순서, 0원 항목도 포함) */
    static List<TripDtos.Amount> summarizeEstimates(List<TripDtos.Estimate> items) {
        Map<String, Long> byCategory = new LinkedHashMap<>();
        TripCodes.EXPENSE.keySet().forEach(k -> byCategory.put(k, 0L));
        items.forEach(e -> byCategory.merge(e.category(), e.amount(), Long::sum));
        return byCategory.entrySet().stream()
                .map(en -> new TripDtos.Amount(en.getKey(), TripCodes.EXPENSE.getOrDefault(en.getKey(), en.getKey()),
                        en.getValue()))
                .toList();
    }

    /** 예산 대비, 항목별(항목 순서), 날짜별(날짜 순서), 낸 사람별(많이 낸 순) 합계 */
    static TripDtos.ExpenseSummary summarize(long budget, List<TripDtos.Expense> items) {
        long total = 0;
        Map<String, Long> byCategory = new LinkedHashMap<>();
        TripCodes.EXPENSE.keySet().forEach(k -> byCategory.put(k, 0L));
        Map<LocalDate, Long> byDay = new TreeMap<>();
        Map<String, long[]> byPayer = new LinkedHashMap<>();
        Map<String, String> payerNames = new LinkedHashMap<>();
        for (TripDtos.Expense e : items) {
            total += e.amount();
            byCategory.merge(e.category(), e.amount(), Long::sum);
            byDay.merge(e.spentOn(), e.amount(), Long::sum);
            String key = e.paidBy() == null ? "none" : String.valueOf(e.paidBy());
            payerNames.putIfAbsent(key, e.paidBy() == null ? "정하지 않음" : e.paidByName());
            byPayer.computeIfAbsent(key, k -> new long[1])[0] += e.amount();
        }
        List<TripDtos.Amount> categories = byCategory.entrySet().stream()
                .map(en -> new TripDtos.Amount(en.getKey(), TripCodes.EXPENSE.getOrDefault(en.getKey(), en.getKey()),
                        en.getValue()))
                .toList();
        List<TripDtos.Amount> days = byDay.entrySet().stream()
                .map(en -> new TripDtos.Amount(en.getKey().toString(), en.getKey().toString(), en.getValue()))
                .toList();
        List<TripDtos.Amount> payers = byPayer.entrySet().stream()
                .map(en -> new TripDtos.Amount(en.getKey(), payerNames.get(en.getKey()), en.getValue()[0]))
                .sorted((a, b) -> Long.compare(b.amount(), a.amount()))
                .toList();
        return new TripDtos.ExpenseSummary(budget, total, budget - total, categories, days, payers);
    }

    // ── 준비물 ─────────────────────────────────────

    @Transactional
    public TripDtos.Packing packing(long teamId, long userId) {
        requireTravel(teamId, userId);
        repo.info(teamId);
        repo.seedPackingOnce(teamId, TripCodes.DEFAULT_PACKING);
        repo.sharePersonalPacking(teamId);
        Map<Long, UserBrief> names = memberMap(teamId);
        Map<Long, List<Long>> checks = repo.packingChecks(teamId);
        List<TripDtos.PackingItem> items = repo.packing(teamId).stream()
                .map(p -> packingView(teamId, p, names, checks, userId))
                .toList();
        int done = (int) items.stream().filter(TripDtos.PackingItem::done).count();
        return new TripDtos.Packing(items, done, items.size(), repo.v2Ready());
    }

    /**
     * 보는 사람 기준으로 바꿔요. 각자 챙기기는 담당자가 없고, done = 내가 챙겼는지, checkedBy = 지금 팀원 중 챙긴 사람.
     * (나간 팀원이 남긴 기록은 세지 않아요)
     */
    private TripDtos.PackingItem packingView(long teamId, TripDtos.PackingItem p, Map<Long, UserBrief> members,
                                            Map<Long, List<Long>> checks, long viewerId) {
        if (!p.personal()) {
            return new TripDtos.PackingItem(p.id(), p.category(), p.name(), p.done(), p.assigneeId(),
                    p.assigneeId() == null ? null : nameOf(teamId, members, p.assigneeId()));
        }
        List<Long> checkedBy = checks.getOrDefault(p.id(), List.of()).stream()
                .filter(members::containsKey).distinct().toList();
        return new TripDtos.PackingItem(p.id(), p.category(), p.name(), checkedBy.contains(viewerId), null, null,
                true, checkedBy);
    }

    @Transactional
    public TripDtos.Packing addPacking(long teamId, long userId, TripDtos.PackingRequest req) {
        requireTravel(teamId, userId);
        String category = TripCodes.requirePacking(req.category());
        boolean personal = Boolean.TRUE.equals(req.personal());
        if (personal) {
            requireV2();
            if (req.assigneeId() != null) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "각자 챙기는 준비물은 담당자를 정하지 않아요");
            }
        }
        checkAssignee(teamId, req.assigneeId());
        repo.insertPacking(teamId, category, req.name().strip(), req.assigneeId(), personal);
        return packing(teamId, userId);
    }

    @Transactional
    public TripDtos.Packing patchPacking(long teamId, long userId, long id, TripDtos.PackingPatch req) {
        requireTravel(teamId, userId);
        TripDtos.PackingItem item = repo.packingItem(teamId, id).orElseThrow(() -> ApiException.notFound("준비물"));
        boolean personal = item.personal();
        // 각자 ↔ 함께 바꾸기: 챙김·담당자를 비우고 새로 시작해요
        if (req.personal() != null && req.personal() != personal) {
            requireV2();
            repo.setPackingPersonal(teamId, id, req.personal());
            personal = req.personal();
            item = new TripDtos.PackingItem(id, item.category(), item.name(), false, null, null, personal, List.of());
        }
        if (personal) {
            if (req.assigneeId() != null) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "각자 챙기는 준비물은 담당자를 정하지 않아요");
            }
            if (req.done() != null) {
                repo.setPackingCheck(id, userId, req.done());
            }
            return packing(teamId, userId);
        }
        Long assignee = req.clearAssignee() ? null : req.assigneeId() != null ? req.assigneeId() : item.assigneeId();
        // 담당자를 바꿀 때만 확인해요 (팀을 나간 사람이 담당이어도 챙김 표시는 돼요)
        if (!Objects.equals(assignee, item.assigneeId())) {
            checkAssignee(teamId, assignee);
        }
        repo.updatePacking(teamId, id, req.done() != null ? req.done() : item.done(), assignee);
        return packing(teamId, userId);
    }

    @Transactional
    public TripDtos.Packing deletePacking(long teamId, long userId, long id) {
        requireTravel(teamId, userId);
        repo.packingItem(teamId, id).orElseThrow(() -> ApiException.notFound("준비물"));
        repo.deletePacking(teamId, id);
        return packing(teamId, userId);
    }

    private void checkAssignee(long teamId, Long assigneeId) {
        if (assigneeId != null && !team.isMember(teamId, assigneeId)) {
            throw bad("담당자는 팀원 중에서 골라 주세요");
        }
    }

    // ── 대시보드 ───────────────────────────────────

    @Transactional
    public TripDtos.Dashboard dashboard(long teamId, long userId) {
        TripDtos.Info info = info(teamId, userId);
        TripDtos.Packing packing = packing(teamId, userId);
        autoComplete(teamId);
        List<TripDtos.ScheduleItem> schedule = repo.schedule(teamId);
        LocalDate today = LocalDate.now(clock.withZone(KST));

        String phase = "UNSET";
        Integer days = null;
        Integer tripDays = null;
        if (info.startDate() != null) {
            LocalDate end = info.endDate() != null ? info.endDate() : info.startDate();
            tripDays = (int) ChronoUnit.DAYS.between(info.startDate(), end) + 1;
            if (today.isBefore(info.startDate())) {
                phase = "BEFORE";
                days = (int) ChronoUnit.DAYS.between(today, info.startDate());
            } else if (!today.isAfter(end)) {
                phase = "DURING";
                days = (int) ChronoUnit.DAYS.between(info.startDate(), today) + 1;
            } else {
                phase = "AFTER";
            }
        }
        // 여행 중이면 오늘, 아니면 오늘 이후 일정이 있는 가장 빠른 날 (다녀왔으면 첫날)
        LocalDate upcomingDay = pickUpcomingDay(schedule, today, phase, info.startDate());
        List<TripDtos.ScheduleItem> upcoming = upcomingDay == null ? List.of()
                : schedule.stream().filter(s -> s.day().equals(upcomingDay)).limit(UPCOMING_LIMIT).toList();

        List<TripDtos.Member> members = team.members(teamId).stream()
                .map(m -> new TripDtos.Member(m.id(), m.name(), m.avatarUrl())).toList();
        int scheduleDone = (int) schedule.stream().filter(TripDtos.ScheduleItem::done).count();
        return new TripDtos.Dashboard(info, phase, days, tripDays, schedule.size(), scheduleDone,
                places.count(teamId), repo.spent(teamId), packing.doneCount(), packing.total(), upcoming,
                upcomingDay, members);
    }

    static LocalDate pickUpcomingDay(List<TripDtos.ScheduleItem> schedule, LocalDate today, String phase,
                                     LocalDate start) {
        if (schedule.isEmpty()) {
            return null;
        }
        if ("DURING".equals(phase)) {
            return today;
        }
        return schedule.stream().map(TripDtos.ScheduleItem::day).filter(d -> !d.isBefore(today)).findFirst()
                .orElse(start != null ? start : schedule.get(0).day());
    }

    // ── 공통 ───────────────────────────────────────

    /** 팀원이고, 여행 팀이고, 표가 있어야 해요 */
    public void requireTravel(long teamId, long userId) {
        team.requireMember(teamId, userId);
        if (!repo.ready()) {
            throw ApiException.conflict(NOT_READY);
        }
        if (!TeamMenus.TRAVEL_TEMPLATE.equals(repo.teamTemplate(teamId))) {
            throw ApiException.badRequest(NOT_TRAVEL);
        }
    }

    /** 2차 마이그레이션(V60)이 필요한 기능 */
    private void requireV2() {
        if (!repo.v2Ready()) {
            throw ApiException.conflict("DB 업데이트(V60 마이그레이션)가 필요해요. 팀장에게 알려 주세요.");
        }
    }

    private void requireManager(long teamId, long userId) {
        if (!team.canManage(teamId, userId)) {
            throw ApiException.forbidden("여행 정보는 팀장·관리자만 바꿀 수 있어요.");
        }
    }

    private Map<Long, UserBrief> memberMap(long teamId) {
        Map<Long, UserBrief> map = new LinkedHashMap<>();
        team.members(teamId).forEach(m -> map.put(m.id(), m));
        return map;
    }

    /** 팀을 나간 사람이면 이름을 따로 찾아요 */
    private String nameOf(long teamId, Map<Long, UserBrief> members, long userId) {
        UserBrief m = members.get(userId);
        if (m != null) {
            return m.name();
        }
        UserBrief u = team.users(teamId, List.of(userId)).get(userId);
        return u == null ? "알 수 없음" : u.name() + " (나간 팀원)";
    }

    private TripDtos.Info toInfo(TripRepository.InfoRow row, boolean canEdit) {
        String label = WeatherRegion.find(row.regionCode()).map(WeatherRegion::label).orElse(null);
        return new TripDtos.Info(row.teamId(), row.destination(), row.regionCode(), label, row.startDate(),
                row.endDate(), row.budget(), row.coverToken() == null ? null : COVER_PREFIX + row.coverToken(), canEdit,
                row.autoDone(), repo.v2Ready(), places.favoriteReady());
    }

    private static String newToken() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            sb.append(String.format("%02x", x));
        }
        return sb.toString();
    }

    /** 파일 앞부분으로 진짜 사진인지 확인. 모르면 null (SVG 는 스크립트가 들어갈 수 있어 받지 않아요) */
    static String sniff(byte[] h) {
        if (h.length >= 8 && (h[0] & 0xff) == 0x89 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G') {
            return "image/png";
        }
        if (h.length >= 3 && (h[0] & 0xff) == 0xFF && (h[1] & 0xff) == 0xD8 && (h[2] & 0xff) == 0xFF) {
            return "image/jpeg";
        }
        if (h.length >= 12 && h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F'
                && h[8] == 'W' && h[9] == 'E' && h[10] == 'B' && h[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }
}
