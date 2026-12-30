package com.orbit.trip;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.orbit.ai.AiClient;
import com.orbit.ai.AiRateLimiter;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.weather.WeatherDtos;

/**
 * 여행 도우미 (여행 팀 화면 옆에 접었다 펴는 패널).
 * <ul>
 *   <li>대화는 사람마다 따로 저장해요 (다른 팀원에게는 안 보여요). "새 대화" 로 지울 수 있어요</li>
 *   <li>여행 정보·일정(장소 사이 직선거리)·저장한 장소·경비·날씨를 AI 서버(/travel/chat)에 같이 보내 답을 받아요</li>
 *   <li>카카오에서 실제 장소(후보)를 먼저 찾고 AI 가 그중에서 골라요. 무엇을 찾을지는 AI 서버(/travel/searches)가 정해요</li>
 *   <li>후보에 없는 이름은 카카오 지역 검색으로 진짜 장소를 찾아 붙여요. 못 찾으면 "찾지 못했어요"</li>
 *   <li>날씨·검색어·후보 찾기는 실패하거나 늦어도 답은 나와요 (그것 없이 답해요)</li>
 *   <li>AI 를 부르는 동안 DB 트랜잭션을 잡지 않아요 (답이 30초까지 걸릴 수 있어요)</li>
 * </ul>
 */
@Service
public class TripChatService {

    private static final Logger log = LoggerFactory.getLogger(TripChatService.class);
    static final int MAX_INPUT = 1000;
    static final int HISTORY = 60;
    static final int CONTEXT_TURNS = 12;
    /** AI 서버 TravelTurn.text 의 max_length (ai-server/app/travel_schemas.py). 넘으면 422 라서 이전 대화는 이만큼만 보내요 */
    static final int MAX_TURN = 4000;
    static final int PER_HOUR = 40;
    static final String NOT_READY = "여행 도우미는 DB 업데이트(V60 마이그레이션) 뒤에 쓸 수 있어요. 팀장에게 알려 주세요.";
    static final String NOT_FOUND = "카카오맵에서 찾지 못했어요";
    static final String NO_KAKAO = "장소 검색 설정(카카오 REST 키)이 필요해요";
    static final String CLEARED = "새 대화를 시작해서 앞의 질문은 남기지 않았어요";
    static final String STILL_ANSWERING = "앞의 질문에 답하고 있어요. 잠시 기다려 주세요";
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter NOW = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");
    private static final int MAX_PLACES = 5;
    /** AI 서버 상한 (ai-server/app/travel_schemas.py) */
    private static final int MAX_WEATHER_DAYS = 15;
    private static final int MAX_CANDIDATE_LINES = 40;
    /** 예보는 오늘부터 10일 뒤까지라서, 그보다 먼 여행은 날씨를 부르지 않아요 */
    private static final int FORECAST_DAYS = 10;
    /** 후보 줄에 거리를 적는 날 수 */
    private static final int DISTANCE_DAYS = 5;

    private final TripChatRepository chats;
    private final TripRepository trips;
    private final PlaceRepository places;
    private final TripService tripService;
    private final TeamLookup team;
    private final KakaoLocalClient kakao;
    private final AiClient ai;
    private final AiRateLimiter limiter;
    private final Clock clock;
    private final TripPlaceFinder finder;
    private final TripWeatherService weather;
    // 준비 단계를 기다리는 시간 (테스트에서 줄여요)
    Duration weatherWait = Duration.ofSeconds(5);
    Duration searchesWait = Duration.ofSeconds(15);
    Duration candidatesWait = Duration.ofSeconds(10);
    /** 답을 기다리는 중인 "팀:사람" */
    private final Map<String, Asking> answering = new ConcurrentHashMap<>();

    /** 답을 기다리는 질문 하나. 기다리는 동안 새 대화를 시작했으면 cleared 라서 답을 저장하지 않아요 */
    private static final class Asking {
        private boolean cleared;
    }

    public TripChatService(TripChatRepository chats, TripRepository trips, PlaceRepository places,
                           TripService tripService, TeamLookup team, KakaoLocalClient kakao, AiClient ai,
                           AiRateLimiter limiter, Clock clock, TripPlaceFinder finder, TripWeatherService weather) {
        this.chats = chats;
        this.trips = trips;
        this.places = places;
        this.tripService = tripService;
        this.team = team;
        this.kakao = kakao;
        this.ai = ai;
        this.limiter = limiter;
        this.clock = clock;
        this.finder = finder;
        this.weather = weather;
    }

    // ── 화면과 주고받는 모양 ─────────────────────────────

    /**
     * 추천 장소 하나. found=false 면 place 가 없고 note 에 이유가 있어요.
     * day·time·minutes·kindLabel 은 "일정에 추가" 창을 미리 채우는 값이에요 (AI 추천이라 비어 있을 수 있어요).
     */
    public record ChatPlace(String name, String reason, String day, String time, Integer minutes, String kindLabel,
                            boolean found, PlaceDtos.Place place, String note) {
    }

    public record Message(long id, String role, String text, List<ChatPlace> places, boolean fake, Instant createdAt) {
    }

    public record Chat(boolean ready, List<Message> messages, int maxInput) {
    }

    public record SendRequest(String message) {
    }

    // AI 서버와 주고받는 모양 (ai-server/app/travel_schemas.py)
    /** places: 그 답에서 추천한 장소 이름 (도우미 말에만) */
    record Turn(String role, String text, List<String> places) {
    }

    record AiRequest(String now, String tripName, String destination, String startDate, String endDate, int members,
                     long budget, long spent, List<String> schedule, List<String> savedPlaces, List<Turn> conversation,
                     List<String> weather, List<String> candidates) {

        AiRequest withCandidates(List<String> lines) {
            return new AiRequest(now, tripName, destination, startDate, endDate, members, budget, spent, schedule,
                    savedPlaces, conversation, weather, lines);
        }
    }

    record AiSearches(List<TripPlaceFinder.Search> searches, String model) {
    }

    /** ref: 후보 목록의 번호 (1부터). 후보에서 고르지 않았으면 null */
    record AiPlace(String name, String area, String reason, String day, String time, Integer minutes, String kind,
                   Integer ref) {
    }

    record AiReply(String reply, List<AiPlace> places, String model) {
    }

    // ── 기능 ─────────────────────────────────────

    public Chat history(long teamId, long userId) {
        tripService.requireTravel(teamId, userId);
        if (!chats.ready()) {
            return new Chat(false, List.of(), MAX_INPUT);
        }
        return new Chat(true, chats.recent(teamId, userId, HISTORY).stream().map(TripChatService::view).toList(),
                MAX_INPUT);
    }

    /** 물어보기: AI 답을 받은 뒤에 질문과 답을 함께 저장해요 (실패하면 아무것도 저장하지 않아요) */
    public List<Message> send(long teamId, long userId, String text) {
        tripService.requireTravel(teamId, userId);
        requireReady();
        String question = text == null ? "" : text.strip();
        if (question.isEmpty()) {
            throw bad("물어볼 말을 적어 주세요");
        }
        if (question.length() > MAX_INPUT) {
            throw bad("한 번에 " + MAX_INPUT + "자까지 물어볼 수 있어요");
        }
        String asker = teamId + ":" + userId;
        Asking asking = new Asking();
        if (answering.putIfAbsent(asker, asking) != null) {
            throw ApiException.conflict(STILL_ANSWERING);
        }
        try {
            return answer(teamId, userId, question, asking);
        } finally {
            answering.remove(asker);
        }
    }

    private List<Message> answer(long teamId, long userId, String question, Asking asking) {
        limiter.check("trip-chat", userId, PER_HOUR);

        List<Turn> conversation = new ArrayList<>();
        chats.recent(teamId, userId, CONTEXT_TURNS)
                .forEach(r -> conversation.add(new Turn(r.role(), clip(r.content()), recommended(r))));
        conversation.add(new Turn("user", question, List.of()));
        // 요청 만들기·후보 찾기·장소 연결이 같은 값을 보게 한 번만 읽어요
        TripRepository.InfoRow info = trips.info(teamId);
        List<TripDtos.ScheduleItem> schedule = trips.schedule(teamId);
        // 일정 장소의 좌표도 필요해서 지도에 보이는 장소를 모두 읽어요
        List<PlaceDtos.Saved> savedPlaces = places.listOnMap(teamId);
        AiRequest request = buildRequest(teamId, userId, conversation, info, schedule, savedPlaces);

        TripPlaceFinder.Session session = finder.open(info.destination(), savedPlaces);
        List<TripPlaceFinder.Candidate> candidates = List.of();
        if (kakao.configured()) {
            List<TripPlaceFinder.Search> searches = searches(request);
            if (!searches.isEmpty()) {
                candidates = candidates(session, searches);
                request = request.withCandidates(candidateLines(candidates, schedule, savedPlaces));
            }
        }
        AiReply reply = ai.postQuick("/travel/chat", request, AiReply.class);
        if (reply == null || reply.reply() == null || reply.reply().isBlank()) {
            throw new BusinessException(ErrorCode.AI_FAILED, "여행 도우미가 답을 만들지 못했어요. 다시 시도해 주세요");
        }
        List<ChatPlace> found = resolve(reply.places(), candidates, savedPlaces, session);

        TripChatRepository.Exchange saved;
        synchronized (asking) {
            if (asking.cleared) {
                throw ApiException.conflict(CLEARED);
            }
            saved = chats.insertExchange(teamId, userId, question, reply.reply().strip(), found, reply.model());
        }
        Instant now = clock.instant();
        return List.of(new Message(saved.questionId(), "user", question, List.of(), false, now),
                new Message(saved.answerId(), "assistant", reply.reply().strip(), found, "fake".equals(reply.model()),
                        now));
    }

    public void clear(long teamId, long userId) {
        tripService.requireTravel(teamId, userId);
        requireReady();
        Asking asking = answering.get(teamId + ":" + userId);
        if (asking == null) {
            chats.clear(teamId, userId);
            return;
        }
        // 다른 탭에서 답을 기다리는 중: 뒤늦게 온 답이 비운 대화에 다시 들어오지 않게 해요
        synchronized (asking) {
            asking.cleared = true;
            chats.clear(teamId, userId);
        }
    }

    // ── 도움 함수 ─────────────────────────────────────

    AiRequest buildRequest(long teamId, long userId, List<Turn> conversation, TripRepository.InfoRow info,
                           List<TripDtos.ScheduleItem> schedule, List<PlaceDtos.Saved> savedPlaces) {
        String tripName = nz(trips.teamName(teamId));
        List<String> saved = savedPlaces.stream().filter(PlaceDtos.Saved::favorite).limit(80)
                .map(p -> {
                    String category = p.category() == null ? "" : lastCategory(p.category());
                    return category.isEmpty() ? p.name() : p.name() + " (" + category + ")";
                })
                .toList();
        long spent = trips.expenses(teamId).stream().mapToLong(TripDtos.Expense::amount).sum();
        return new AiRequest(LocalDateTime.now(clock.withZone(KST)).format(NOW), tripName, nz(info.destination()),
                info.startDate() == null ? null : info.startDate().toString(),
                info.endDate() == null ? null : info.endDate().toString(), team.members(teamId).size(), info.budget(),
                spent, scheduleLines(schedule, savedPlaces), saved, conversation, weather(teamId, userId, info),
                List.of());
    }

    // ── 일정과 거리 ───────────────────────────────────

    /** 일정 줄. 시간이 있는 바로 앞 일정(같은 날)과 위치를 둘 다 알면 직선거리를 붙여요 */
    static List<String> scheduleLines(List<TripDtos.ScheduleItem> schedule, List<PlaceDtos.Saved> saved) {
        List<String> out = new ArrayList<>();
        TripDtos.ScheduleItem before = null;
        for (TripDtos.ScheduleItem s : schedule.stream().limit(120).toList()) {
            String line = scheduleLine(s);
            if (s.startTime() != null) {
                if (before != null && before.day().equals(s.day())) {
                    KakaoLocalClient.Point from = position(before, saved);
                    KakaoLocalClient.Point to = position(s, saved);
                    if (from != null && to != null) {
                        line += " (앞 일정에서 직선 " + TripPlaceFinder.distance(meters(from, to.lat(), to.lng())) + ")";
                    }
                }
                before = s;
            }
            out.add(line);
        }
        return out;
    }

    /** 일정의 위치: 연결된 저장한 장소, 없으면 장소 이름이 같은 저장한 장소. 모르면 null (카카오를 새로 부르지 않아요) */
    private static KakaoLocalClient.Point position(TripDtos.ScheduleItem s, List<PlaceDtos.Saved> saved) {
        PlaceDtos.Saved hit = saved.stream()
                .filter(p -> s.placeId() != null && p.id() == s.placeId())
                .findFirst()
                .orElse(null);
        String name = TripPlaceFinder.normalize(s.placeName());
        if (hit == null && !name.isEmpty()) {
            hit = saved.stream()
                    .filter(p -> TripPlaceFinder.normalize(p.name()).equals(name))
                    .findFirst()
                    .orElse(null);
        }
        if (hit == null || !PlaceService.inKorea(hit.lat(), hit.lng())) {
            return null;
        }
        return new KakaoLocalClient.Point(hit.lat(), hit.lng(), hit.name());
    }

    private static double meters(KakaoLocalClient.Point from, double lat, double lng) {
        return PlaceService.meters(from.lat(), from.lng(), lat, lng);
    }

    // ── 후보 ───────────────────────────────────────

    /** 무엇을 찾을지 AI 에게 물어요. AI 서버가 꺼져 있으면 바로 알리고, 그 밖의 실패는 후보 없이 답해요 */
    private List<TripPlaceFinder.Search> searches(AiRequest request) {
        try {
            AiSearches out = within(searchesWait, true,
                    () -> ai.postQuick("/travel/searches", request, AiSearches.class));
            return out == null || out.searches() == null ? List.of()
                    : out.searches().stream().filter(Objects::nonNull).toList();
        } catch (BusinessException e) {
            if (e.getErrorCode() == ErrorCode.AI_SERVER_UNAVAILABLE) {
                throw e;
            }
            log.warn("여행 도우미: 검색어를 만들지 못했어요: {}", e.getMessage());
        } catch (Exception e) {
            log.warn("여행 도우미: 검색어를 만들지 못했어요: {}", e.toString());
        }
        return List.of();
    }

    private List<TripPlaceFinder.Candidate> candidates(TripPlaceFinder.Session session,
                                                       List<TripPlaceFinder.Search> searches) {
        try {
            return within(candidatesWait, true, () -> session.candidates(searches));
        } catch (Exception e) {
            log.warn("여행 도우미: 장소 후보를 찾지 못했어요: {}", e.toString());
            return List.of();
        }
    }

    /** 후보 한 줄: 이름 · 분류 · 주소 · 저장한 곳 · 어디서 찾았는지 · 일정에서 거리 (모르는 칸은 빼요) */
    List<String> candidateLines(List<TripPlaceFinder.Candidate> candidates, List<TripDtos.ScheduleItem> schedule,
                                List<PlaceDtos.Saved> saved) {
        LocalDate today = LocalDate.now(clock.withZone(KST));
        Map<String, Long> savedIds = savedIds(saved);
        record Stop(TripDtos.ScheduleItem item, KakaoLocalClient.Point point) {
        }
        List<Stop> stops = schedule.stream()
                .filter(s -> !s.day().isBefore(today))
                .map(s -> new Stop(s, position(s, saved)))
                .filter(s -> s.point() != null)
                .toList();
        return candidates.stream().limit(MAX_CANDIDATE_LINES).map(c -> {
            KakaoLocalClient.Doc d = c.doc();
            // 날짜마다 가장 가까운 일정 하나
            Map<LocalDate, Stop> nearest = new TreeMap<>();
            for (Stop s : stops) {
                nearest.merge(s.item().day(), s, (a, b) ->
                        meters(a.point(), d.lat(), d.lng()) <= meters(b.point(), d.lat(), d.lng()) ? a : b);
            }
            String distance = nearest.entrySet().stream().limit(DISTANCE_DAYS)
                    .map(e -> e.getKey() + " " + shortName(e.getValue().item()) + "에서 직선 "
                            + TripPlaceFinder.distance(meters(e.getValue().point(), d.lat(), d.lng())))
                    .collect(Collectors.joining(", "));
            // 지번 주소에는 동 이름이 있어서 먼저 써요
            String address = d.address() != null ? d.address() : d.roadAddress();
            return Stream.of(d.name(), d.categoryName() == null ? "" : lastCategory(d.categoryName()), nz(address),
                            savedIds.containsKey("KAKAO:" + d.id()) ? "저장한 곳" : "", c.from(), distance)
                    .filter(part -> !part.isBlank())
                    .collect(Collectors.joining(" · "));
        }).toList();
    }

    private static String shortName(TripDtos.ScheduleItem s) {
        String name = s.placeName() != null && !s.placeName().isBlank() ? s.placeName() : s.title();
        return name.length() <= 20 ? name : name.substring(0, 20);
    }

    /** (출처, 외부 id) → 즐겨찾기 id */
    private static Map<String, Long> savedIds(List<PlaceDtos.Saved> saved) {
        Map<String, Long> out = new HashMap<>();
        saved.stream().filter(PlaceDtos.Saved::favorite)
                .forEach(s -> out.put(s.source() + ":" + s.externalId(), s.id()));
        return out;
    }

    // ── 날씨 ───────────────────────────────────────

    /** 여행 날짜의 예보 줄. 예보가 있을 수 없는 날짜면 부르지 않고, 늦거나 실패하면 빈 목록 */
    private List<String> weather(long teamId, long userId, TripRepository.InfoRow info) {
        LocalDate today = LocalDate.now(clock.withZone(KST));
        LocalDate start = info.startDate();
        if (start == null || start.isAfter(today.plusDays(FORECAST_DAYS))
                || (info.endDate() != null ? info.endDate() : start).isBefore(today)) {
            return List.of();
        }
        try {
            // 늦은 호출은 끊지 않아요: 다음 질문 때 캐시로 쓰여요
            return weatherLines(within(weatherWait, false, () -> weather.weather(teamId, userId)));
        } catch (Exception e) {
            log.warn("여행 도우미: 날씨를 받지 못했어요: {}", e.toString());
            return List.of();
        }
    }

    static List<String> weatherLines(TripDtos.TripWeather w) {
        if (w == null || !"READY".equals(w.state())) {
            return List.of();
        }
        List<String> days = w.tripDays().stream()
                .filter(d -> !"PAST".equals(d.status()))
                .limit(MAX_WEATHER_DAYS)
                .map(TripChatService::weatherLine)
                .filter(Objects::nonNull)
                .toList();
        if (days.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        out.add("예보 지역: " + nz(w.regionLabel()) + " (" + nz(w.city()) + ")");
        out.addAll(days);
        return out;
    }

    /** "2026-12-20: 흐리고 비, 최저 2도, 최고 8도, 강수확률 60% (오전 구름많음 30% / 오후 비 60%)". 적을 게 없으면 null */
    private static String weatherLine(TripDtos.WeatherDay day) {
        if ("NOT_YET".equals(day.status())) {
            return day.date() + ": 아직 예보 없음";
        }
        if ("MISSING".equals(day.status())) {
            return day.date() + ": 예보를 받지 못함";
        }
        WeatherDtos.DayForecast f = day.forecast();
        if (f == null) {
            return null;
        }
        String whole = Stream.of(f.text(),
                        f.minTemp() == null ? null : "최저 " + f.minTemp() + "도",
                        f.maxTemp() == null ? null : "최고 " + f.maxTemp() + "도",
                        f.pop() == null ? null : "강수확률 " + f.pop() + "%")
                .filter(s -> s != null && !s.isBlank())
                .collect(Collectors.joining(", "));
        String halves = Stream.of(half("오전", f.am()), half("오후", f.pm()))
                .filter(Objects::nonNull)
                .collect(Collectors.joining(" / "));
        if (whole.isEmpty() && halves.isEmpty()) {
            return null;
        }
        return day.date() + ": " + whole + (halves.isEmpty() ? "" : " (" + halves + ")");
    }

    private static String half(String label, WeatherDtos.HalfDay h) {
        if (h == null) {
            return null;
        }
        String value = Stream.of(h.text(), h.pop() == null ? null : h.pop() + "%")
                .filter(s -> s != null && !s.isBlank())
                .collect(Collectors.joining(" "));
        return value.isEmpty() ? null : label + " " + value;
    }

    /**
     * 가상 스레드에서 부르고 정한 시간까지만 기다려요. cancel 이면 늦은 일을 끊어요.
     * (try-with-resources executor 는 닫을 때 끝까지 기다려서 쓰지 않아요)
     */
    private static <T> T within(Duration limit, boolean cancel, Callable<T> work)
            throws InterruptedException, ExecutionException, TimeoutException {
        FutureTask<T> task = new FutureTask<>(work);
        Thread.ofVirtual().start(task);
        try {
            return task.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            if (cancel) {
                task.cancel(true);
            }
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw e;
        }
    }

    static String scheduleLine(TripDtos.ScheduleItem s) {
        StringBuilder b = new StringBuilder(s.day().toString());
        b.append(' ').append(s.startTime() == null ? "시간 없음" : s.startTime().toString());
        if (s.durationMinutes() != null) {
            b.append(" (").append(s.durationMinutes()).append("분)");
        }
        b.append(' ').append(s.title());
        String kind = s.kindLabel() != null && !s.kindLabel().isBlank() ? s.kindLabel() : null;
        if (kind != null) {
            b.append(" [").append(kind).append(']');
        }
        if (s.placeName() != null && !s.placeName().isBlank()) {
            b.append(" @").append(s.placeName());
        }
        if (s.done()) {
            b.append(" (완료)");
        }
        return b.toString();
    }

    /**
     * AI 가 추천한 장소를 진짜 장소에 연결해요: 후보 번호 → 이름이 같은 후보 → 이름이 같은 저장한 장소 → 카카오에서 확인.
     * 키가 없거나 실패해도 답은 보여 줘요 (장소만 "찾지 못했어요")
     */
    List<ChatPlace> resolve(List<AiPlace> ideas, List<TripPlaceFinder.Candidate> candidates,
                            List<PlaceDtos.Saved> saved, TripPlaceFinder.Session session) {
        if (ideas == null || ideas.isEmpty()) {
            return List.of();
        }
        List<AiPlace> list = ideas.stream().filter(p -> p != null && p.name() != null && !p.name().isBlank())
                .limit(MAX_PLACES).toList();
        if (!kakao.configured()) {
            return list.stream().map(p -> missing(p, NO_KAKAO)).toList();
        }
        Map<String, Long> savedIds = savedIds(saved);
        Set<String> used = new HashSet<>();
        List<ChatPlace> out = new ArrayList<>();
        for (AiPlace p : list) {
            try {
                PlaceDtos.Place place = match(p, candidates, saved, savedIds, session);
                if (place == null) {
                    out.add(missing(p, NOT_FOUND));
                } else if (used.add(place.externalId())) {
                    out.add(new ChatPlace(p.name(), p.reason(), p.day(), p.time(), p.minutes(), nz(p.kind()), true,
                            place, null));
                }
            } catch (PlaceApiException e) {
                log.warn("여행 도우미: 장소를 찾지 못했어요 ({}): {}", e.kind(), e.getMessage());
                out.add(missing(p, e.kind() == PlaceApiException.Kind.NO_KEY ? NO_KAKAO : "장소를 찾지 못했어요. 잠시 뒤에 다시 물어봐 주세요"));
            }
        }
        return out;
    }

    private PlaceDtos.Place match(AiPlace p, List<TripPlaceFinder.Candidate> candidates, List<PlaceDtos.Saved> saved,
                                  Map<String, Long> savedIds, TripPlaceFinder.Session session) {
        String name = TripPlaceFinder.normalize(p.name());
        KakaoLocalClient.Doc doc = null;
        if (p.ref() != null && p.ref() >= 1 && p.ref() <= candidates.size()) {
            KakaoLocalClient.Doc picked = candidates.get(p.ref() - 1).doc();
            if (TripPlaceFinder.similar(p.name(), picked.name())) {
                doc = picked;
            }
        }
        if (doc == null) {
            doc = candidates.stream().map(TripPlaceFinder.Candidate::doc)
                    .filter(d -> TripPlaceFinder.normalize(d.name()).equals(name))
                    .findFirst().orElse(null);
        }
        if (doc == null) {
            PlaceDtos.Saved hit = saved.stream()
                    .filter(s -> "KAKAO".equals(s.source()) && s.lat() != null && s.lng() != null
                            && TripPlaceFinder.normalize(s.name()).equals(name))
                    .findFirst().orElse(null);
            if (hit != null) {
                return new PlaceDtos.Place("KAKAO", hit.externalId(), hit.kind(), hit.name(), hit.category(),
                        hit.phone(), hit.address(), hit.roadAddress(), hit.lat(), hit.lng(), hit.placeUrl(), null,
                        hit.favorite() ? hit.id() : null);
            }
            doc = session.verify(p.area(), p.name());
        }
        return doc == null ? null
                : PlaceService.toPlace(doc,
                        PlaceService.isTransport(doc) ? PlaceService.TRANSPORT : kindOf(doc.categoryCode()), savedIds.get("KAKAO:" + doc.id()));
    }

    static String kindOf(String categoryCode) {
        if (categoryCode == null) {
            return "SIGHT";
        }
        return switch (categoryCode) {
            case "FD6", "CE7" -> "FOOD";
            case "AD5" -> "STAY";
            default -> "SIGHT";
        };
    }

    /** "음식점 > 한식 > 순두부" → "순두부". ">" 만 있는 값처럼 쓸 만한 조각이 없으면 "" (이미 저장된 값도 살아나야 해요) */
    static String lastCategory(String c) {
        String[] parts = c.split(">");
        for (int i = parts.length - 1; i >= 0; i--) {
            String part = parts[i].strip();
            if (!part.isEmpty()) {
                return part;
            }
        }
        return "";
    }

    /** 이전 대화 한 칸을 AI 서버 상한(MAX_TURN) 안으로 잘라요. 저장·화면 내용은 그대로예요 */
    static String clip(String text) {
        if (text == null || text.length() <= MAX_TURN) {
            return text;
        }
        // 파이썬은 코드포인트로 세서 UTF-16 길이 이하면 안전해요. 이모지 같은 글자를 반으로 가르지 않게 해요
        int end = MAX_TURN;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    /** 그 답에서 추천한 장소 이름 (다음 질문의 "두 번째", "거기" 를 알아듣게) */
    private static List<String> recommended(TripChatRepository.Row r) {
        if (!"assistant".equals(r.role()) || r.places() == null) {
            return List.of();
        }
        return r.places().stream()
                .filter(Objects::nonNull)
                .map(p -> {
                    if (p.found()) {
                        // 예전 기록은 found 인데 place 가 없을 수 있어요
                        return p.place() != null && p.place().name() != null ? p.place().name() : p.name();
                    }
                    return p.name() == null || p.name().isBlank() ? null : p.name() + " (카카오맵에서 못 찾음)";
                })
                .filter(name -> name != null && !name.isBlank())
                .limit(MAX_PLACES)
                .toList();
    }

    private static ChatPlace missing(AiPlace p, String note) {
        return new ChatPlace(p.name(), p.reason(), p.day(), p.time(), p.minutes(), nz(p.kind()), false, null, note);
    }

    private static Message view(TripChatRepository.Row r) {
        // 예전 기록은 found 인데 place 가 없을 수 있어요. 화면은 found 면 place 가 있다고 믿으니 여기서 맞춰요
        List<ChatPlace> places = r.places() == null ? List.of() : r.places().stream().filter(Objects::nonNull)
                .map(p -> p.found() && p.place() == null ? new ChatPlace(p.name(), p.reason(), p.day(), p.time(),
                        p.minutes(), p.kindLabel(), false, null, p.note() == null ? NOT_FOUND : p.note()) : p)
                .toList();
        return new Message(r.id(), r.role(), r.content(), places, "fake".equals(r.model()), r.createdAt());
    }

    private void requireReady() {
        if (!chats.ready()) {
            throw ApiException.conflict(NOT_READY);
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }
}
