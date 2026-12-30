package com.orbit.weather;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.weather.KmaClient.KmaException;
import com.orbit.weather.WeatherDtos.DayForecast;
import com.orbit.weather.WeatherDtos.HourForecast;
import com.orbit.weather.WeatherDtos.RegionItem;
import com.orbit.weather.WeatherDtos.TeamWeather;

import tools.jackson.databind.JsonNode;

/**
 * 팀 날씨: 팀이 고른 지역(시·도)의 오늘~10일 뒤 일별 예보.
 * <ul>
 *   <li>지역은 팀장·관리자가 정해요. 안 정했으면 서울</li>
 *   <li>기상청 응답은 지역마다 발표 시각이나 날짜(한국)가 바뀔 때까지 기억해요 (팀이 많아도 지역당 발표마다
 *       3번만 불러요). 실패한 쪽은 5분 뒤, 앞 발표로 대신 받은 쪽은 15분 뒤에 다시 불러요</li>
 *   <li>지역마다 한 요청만 기상청을 불러요. 그동안 온 요청은 예전 예보를 바로 받거나, 없으면 잠깐 기다려요</li>
 *   <li>키(KMA_SERVICE_KEY)가 없거나 기상청이 안 되면 available=false 와 안내 문구. 다른 기능에는 영향이 없어요</li>
 * </ul>
 */
@Service
public class WeatherService {

    static final String NO_KEY = "날씨 API 키가 아직 없어요. 서버 .env 에 KMA_SERVICE_KEY(공공데이터포털 기상청 단기예보·중기예보 키)를 넣어 주세요.";
    static final String KEY_REJECTED = "기상청이 날씨 API 키를 아직 받지 않아요. 발급 직후면 1~2시간 뒤에 다시 해 보고, 단기예보·중기예보 둘 다 활용 신청했는지 확인해 주세요.";
    static final String LIMIT = "오늘 날씨 API 호출 한도를 넘었어요. 내일 다시 보여요.";
    static final String KMA_ERROR = "기상청에서 날씨를 받지 못했어요. 잠시 뒤 다시 해 보세요.";
    static final String MID_MISSING = "4일 뒤부터의 예보(중기예보)를 받지 못해서 3일 치만 보여요.";
    static final String SHORT_MISSING = "오늘~3일 뒤 예보(단기예보)를 받지 못해서 그 뒤 예보만 보여요.";
    static final String NO_COLUMN = "서버 DB 에 날씨 지역 칸이 아직 없어요. 담당자가 마이그레이션(V43)을 적용하면 바꿀 수 있어요.";

    private static final Logger log = LoggerFactory.getLogger(WeatherService.class);
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final Duration RETRY_AFTER = Duration.ofMinutes(5);
    /** 앞 발표로 대신 받았을 때 이번 발표를 다시 찾는 간격. 중기예보는 몇 시간씩 늦는 날이 있어서 드문드문 물어봐요 */
    private static final Duration LATE_RETRY_AFTER = Duration.ofMinutes(15);
    /** 중기예보: 이번 발표가 비어 있으면 12시간씩 앞으로, 모두 몇 번까지 */
    private static final int MID_TRIES = 3;

    /** 지역 하나의 예보 */
    record Forecast(List<DayForecast> days, List<HourForecast> hours, LocalDateTime shortIssued, LocalDateTime midIssued,
                    String message, boolean complete) {
    }

    private record Cached(LocalDate day, LocalDateTime shortBase, LocalDateTime midBase, ShortPart near, MidPart far,
                          Forecast forecast, Instant fetchedAt) {
    }

    private final KmaClient kma;
    private final TeamLookup team;
    private final WeatherRepository repo;
    private final Clock clock;
    private final Map<WeatherRegion, Cached> cache = new ConcurrentHashMap<>();
    /** 지역마다 기상청을 부르는 중이라는 표시 */
    private final Map<WeatherRegion, ReentrantLock> fetching = new ConcurrentHashMap<>();
    /** 예전 예보가 없을 때 다른 요청이 받아 오기를 기다리는 시간 (테스트에서 줄여요) */
    Duration waitLimit = Duration.ofSeconds(10);

    public WeatherService(KmaClient kma, TeamLookup team, WeatherRepository repo, Clock clock) {
        this.kma = kma;
        this.team = team;
        this.repo = repo;
        this.clock = clock;
    }

    public List<RegionItem> regions() {
        return Arrays.stream(WeatherRegion.values()).map(RegionItem::of).toList();
    }

    public TeamWeather teamWeather(long teamId, long userId) {
        team.requireMember(teamId, userId);
        var saved = repo.region(teamId);
        WeatherRegion region = saved.orElse(WeatherRegion.DEFAULT);
        boolean canEdit = team.canManage(teamId, userId);
        if (!kma.configured()) {
            return new TeamWeather(false, NO_KEY, RegionItem.of(region), saved.isPresent(), canEdit, List.of(), List.of(), null, null);
        }
        Forecast f = forecast(region);
        return new TeamWeather(!f.days().isEmpty(), f.message(), RegionItem.of(region), saved.isPresent(), canEdit,
                f.days(), fromNow(f.hours()), offset(f.shortIssued()), offset(f.midIssued()));
    }

    /**
     * 정한 지역의 일별 예보 (다른 기능이 쓸 때, 예: 여행 템플릿의 여행지 날씨).
     * 권한 확인은 부르는 쪽이 해요. 팀 날씨와 같은 기억(캐시)을 써서 기상청을 더 부르지 않아요.
     * regionSaved 는 항상 true, canEdit 은 false 예요.
     */
    public TeamWeather regionWeather(WeatherRegion region) {
        if (!kma.configured()) {
            return new TeamWeather(false, NO_KEY, RegionItem.of(region), true, false, List.of(), List.of(), null, null);
        }
        Forecast f = forecast(region);
        return new TeamWeather(!f.days().isEmpty(), f.message(), RegionItem.of(region), true, false,
                f.days(), fromNow(f.hours()), offset(f.shortIssued()), offset(f.midIssued()));
    }

    /** 키(KMA_SERVICE_KEY)가 있는지 */
    public boolean configured() {
        return kma.configured();
    }

    public RegionItem setRegion(long teamId, long userId, String code) {
        team.requireMember(teamId, userId);
        if (!team.canManage(teamId, userId)) {
            throw ApiException.forbidden("날씨 지역은 팀장·관리자만 바꿀 수 있어요.");
        }
        WeatherRegion region = WeatherRegion.find(code)
                .orElseThrow(() -> ApiException.badRequest("모르는 지역이에요: " + code));
        if (!repo.ready()) {
            throw ApiException.conflict(NO_COLUMN);
        }
        repo.save(teamId, region);
        return RegionItem.of(region);
    }

    /** 지역 예보 (날짜와 발표 시각이 같으면 기억해 둔 것) */
    Forecast forecast(WeatherRegion region) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(KST));
        LocalDate today = now.toLocalDate();
        LocalDateTime shortBase = KmaSchedule.shortBase(now);
        LocalDateTime midBase = KmaSchedule.midBase(now);
        Cached hit = cache.get(region);
        if (fresh(hit, today, shortBase, midBase)) {
            return hit.forecast();
        }
        ReentrantLock lock = fetching.computeIfAbsent(region, r -> new ReentrantLock());
        if (!lock.tryLock()) {
            // 다른 요청이 받는 중: 예전 예보가 있으면 지난 날짜를 빼고 바로 줘요
            Forecast old = fromToday(cache.get(region), today);
            if (old != null) {
                return old;
            }
            if (!await(lock)) {
                return new Forecast(List.of(), List.of(), null, null, KMA_ERROR, false); // 기억하지 않아요
            }
        }
        try {
            hit = cache.get(region);
            if (fresh(hit, today, shortBase, midBase)) {
                return hit.forecast();
            }
            Cached fetched = fetch(region, today, shortBase, midBase, sameIssue(hit, today, shortBase, midBase) ? hit : null);
            cache.put(region, fetched);
            return fetched.forecast();
        } finally {
            lock.unlock();
        }
    }

    private boolean await(ReentrantLock lock) {
        try {
            return lock.tryLock(waitLimit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** 기억해 둔 예보에서 오늘부터의 날짜만. 남는 게 없으면 null */
    private static Forecast fromToday(Cached c, LocalDate today) {
        if (c == null) {
            return null;
        }
        Forecast f = c.forecast();
        List<DayForecast> days = f.days().stream().filter(d -> !d.date().isBefore(today)).toList();
        return days.isEmpty() ? null : new Forecast(days, f.hours(), f.shortIssued(), f.midIssued(), f.message(), f.complete());
    }

    private boolean fresh(Cached c, LocalDate today, LocalDateTime shortBase, LocalDateTime midBase) {
        if (!sameIssue(c, today, shortBase, midBase)) {
            return false;
        }
        boolean failed = c.near().error() != null || c.far().error() != null;
        return c.forecast().complete()
                || c.fetchedAt().plus(failed ? RETRY_AFTER : LATE_RETRY_AFTER).isAfter(clock.instant());
    }

    private static boolean sameIssue(Cached c, LocalDate today, LocalDateTime shortBase, LocalDateTime midBase) {
        return c != null && c.day().equals(today) && c.shortBase().equals(shortBase) && c.midBase().equals(midBase);
    }

    /** 단기예보 (오늘~3일 뒤). error 가 있으면 받지 못한 것 */
    private record ShortPart(Map<LocalDate, DayForecast> days, List<HourForecast> hours, LocalDateTime issued,
                             KmaException error) {
    }

    /** 중기예보 (4일 뒤부터) */
    private record MidPart(Map<LocalDate, DayForecast> days, LocalDateTime issued, KmaException error) {
    }

    /**
     * old: 같은 날·같은 발표를 기다리며 받아 둔 것 (없으면 null). 이번 발표로 잘 받은 쪽은 다시 부르지 않고,
     * 앞 발표로 대신 받았거나 실패한 쪽만 다시 불러요. 다시 불러서 실패하면 받아 둔 것을 계속 써요
     */
    private Cached fetch(WeatherRegion region, LocalDate today, LocalDateTime shortBase, LocalDateTime midBase,
                         Cached old) {
        ShortPart near = old != null && shortBase.equals(old.near().issued()) ? old.near() : fetchShort(region, shortBase);
        if (near.error() != null && old != null && old.near().error() == null) {
            near = old.near();
        }
        MidPart far = old != null && midBase.equals(old.far().issued()) ? old.far() : fetchMid(region, midBase);
        if (far.error() != null && old != null && old.far().error() == null) {
            far = old.far();
        }
        KmaException shortError = near.error();
        KmaException midError = far.error();
        if (shortError != null || midError != null) {
            log.warn("날씨 {} 일부를 받지 못했어요 (단기: {}, 중기: {})", region,
                    shortError == null ? "정상" : shortError.kind() + " " + shortError.getMessage(),
                    midError == null ? "정상" : midError.kind() + " " + midError.getMessage());
        }
        List<DayForecast> days = ForecastBuilder.merge(near.days(), far.days(), today);
        String message = message(shortError, midError, days.isEmpty());
        // 앞 발표로 대신 받았으면 아직 다 받은 게 아니에요. 잠시 뒤에 이번 발표를 다시 찾아요
        boolean complete = shortBase.equals(near.issued()) && midBase.equals(far.issued());
        return new Cached(today, shortBase, midBase, near, far,
                new Forecast(days, near.hours(), near.issued(), far.issued(), message, complete), clock.instant());
    }

    /** 발표 직후라 비어 있으면 바로 앞 발표로 받아요 */
    private ShortPart fetchShort(WeatherRegion region, LocalDateTime shortBase) {
        try {
            List<JsonNode> items;
            LocalDateTime issued = shortBase;
            try {
                items = kma.vilageFcst(shortBase, region.grid().nx(), region.grid().ny());
            } catch (KmaException e) {
                if (e.kind() != KmaException.Kind.NO_DATA) {
                    throw e;
                }
                issued = KmaSchedule.previousShort(shortBase);
                items = kma.vilageFcst(issued, region.grid().nx(), region.grid().ny());
            }
            Map<LocalDate, DayForecast> days = ForecastBuilder.fromShort(items);
            if (days.isEmpty()) {
                throw new KmaException(KmaException.Kind.ERROR, "단기예보에서 읽을 수 있는 날짜가 없어요");
            }
            return new ShortPart(days, ForecastBuilder.hours(items), issued, null);
        } catch (KmaException e) {
            return new ShortPart(Map.of(), List.of(), null, e);
        } catch (RuntimeException e) {
            // 모양이 이상한 응답이면 이 예보만 못 쓴 걸로 해요
            return new ShortPart(Map.of(), List.of(), null, unreadable(e));
        }
    }

    /**
     * 육상·기온을 같은 발표 시각으로 함께 받아요. 발표가 늦게 올라오는 날이 있어서, 하나라도 비어 있으면
     * 둘 다 앞 발표로, 두 번 앞 발표까지 찾아요
     */
    private MidPart fetchMid(WeatherRegion region, LocalDateTime midBase) {
        try {
            LocalDateTime tmFc = midBase;
            for (int attempt = 0; ; attempt++) {
                try {
                    JsonNode land = kma.midLand(region.landRegId(), tmFc);
                    JsonNode ta = kma.midTa(region.taRegId(), tmFc);
                    return new MidPart(ForecastBuilder.fromMid(land, ta, tmFc.toLocalDate()), tmFc, null);
                } catch (KmaException e) {
                    if (e.kind() != KmaException.Kind.NO_DATA || attempt >= MID_TRIES - 1) {
                        throw e;
                    }
                    tmFc = KmaSchedule.previousMid(tmFc);
                }
            }
        } catch (KmaException e) {
            return new MidPart(Map.of(), null, e);
        } catch (RuntimeException e) {
            return new MidPart(Map.of(), null, unreadable(e));
        }
    }

    private static KmaException unreadable(RuntimeException e) {
        return new KmaException(KmaException.Kind.ERROR, "응답을 읽지 못했어요: " + e.getClass().getSimpleName());
    }

    private static String message(KmaException shortError, KmaException midError, boolean empty) {
        if (shortError == null && midError == null) {
            return null;
        }
        KmaException worst = shortError != null ? shortError : midError;
        if (midError != null && midError.kind() == KmaException.Kind.KEY_REJECTED) {
            worst = midError;
        }
        if (empty || worst.kind() == KmaException.Kind.KEY_REJECTED || worst.kind() == KmaException.Kind.LIMIT) {
            return switch (worst.kind()) {
                case KEY_REJECTED -> KEY_REJECTED;
                case LIMIT -> LIMIT;
                default -> KMA_ERROR;
            };
        }
        return shortError != null ? SHORT_MISSING : MID_MISSING;
    }

    /** 지난 시각은 빼요. 예보는 발표 때 한 번만 받아 두고 다음 발표까지 쓰니, 보낼 때마다 지금 시각으로 걸러요 */
    private List<HourForecast> fromNow(List<HourForecast> hours) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(KST)).truncatedTo(ChronoUnit.HOURS);
        return hours.stream().filter(h -> !h.date().atTime(h.hour(), 0).isBefore(now)).toList();
    }

    private static OffsetDateTime offset(LocalDateTime t) {
        return t == null ? null : t.atZone(KST).toOffsetDateTime();
    }
}
