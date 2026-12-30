package com.orbit.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.weather.KmaClient.KmaException;
import com.orbit.weather.KmaClient.KmaException.Kind;
import com.orbit.weather.WeatherDtos.TeamWeather;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class WeatherServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    /** 2026-12-01 12:00 (한국) → 단기 11시 발표, 중기 06시 발표 */
    private static final Instant NOON = LocalDateTime.of(2026, 12, 1, 12, 0).atZone(KST).toInstant();
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

    private KmaClient kma;
    private TeamLookup team;
    private WeatherRepository repo;
    private MutableClock clock;
    private WeatherService service;

    /** 시간을 옮길 수 있는 시계 */
    static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return KST;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @BeforeEach
    void setUp() {
        kma = mock(KmaClient.class);
        team = mock(TeamLookup.class);
        repo = mock(WeatherRepository.class);
        clock = new MutableClock(NOON);
        service = new WeatherService(kma, team, repo, clock);
        when(kma.configured()).thenReturn(true);
        when(team.isMember(1L, 7L)).thenReturn(true);
        when(repo.region(1L)).thenReturn(Optional.of(WeatherRegion.BUSAN));
        when(repo.ready()).thenReturn(true);
    }

    private static List<JsonNode> shortItems(LocalDate date) {
        List<JsonNode> items = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            for (String[] cv : new String[][] {{"SKY", "1"}, {"PTY", "0"}, {"POP", "10"}, {"TMP", "4"}}) {
                ObjectNode n = JSON.createObjectNode();
                n.put("category", cv[0]);
                n.put("fcstDate", date.toString().replace("-", ""));
                n.put("fcstTime", String.format("%02d00", h));
                n.put("fcstValue", cv[1]);
                items.add(n);
            }
        }
        return items;
    }

    private static JsonNode land() {
        ObjectNode n = JSON.createObjectNode();
        n.put("wf4Am", "흐림");
        n.put("wf4Pm", "흐리고 비");
        return n;
    }

    private static JsonNode ta() {
        ObjectNode n = JSON.createObjectNode();
        n.put("taMin4", 1);
        n.put("taMax4", 8);
        return n;
    }

    private void kmaWorks() {
        List<JsonNode> items = new ArrayList<>(shortItems(TODAY));
        items.addAll(shortItems(TODAY.plusDays(1)));
        when(kma.vilageFcst(any(), anyInt(), anyInt())).thenReturn(items);
        when(kma.midLand(anyString(), any())).thenReturn(land());
        when(kma.midTa(anyString(), any())).thenReturn(ta());
    }

    @Test
    void 시간대별_예보는_지금_시각부터_보내요() {
        kmaWorks();
        clock.now = NOON.plus(Duration.ofMinutes(90)); // 13:30 → 13시부터
        TeamWeather w = service.teamWeather(1L, 7L);
        assertThat(w.hours()).hasSize(11 + 24);
        assertThat(w.hours().get(0).date()).isEqualTo(TODAY);
        assertThat(w.hours().get(0).hour()).isEqualTo(13);

        // 기상청을 다시 부르지 않아도 시간이 지나면 지난 시각이 빠져요
        clock.now = NOON.plus(Duration.ofMinutes(120)); // 14:00
        assertThat(service.teamWeather(1L, 7L).hours().get(0).hour()).isEqualTo(14);
        verify(kma, times(1)).vilageFcst(any(), anyInt(), anyInt());
    }

    @Test
    void 팀_지역의_단기_중기_예보를_합쳐요() {
        kmaWorks();
        TeamWeather w = service.teamWeather(1L, 7L);

        assertThat(w.available()).isTrue();
        assertThat(w.message()).isNull();
        assertThat(w.region().code()).isEqualTo("BUSAN");
        assertThat(w.regionSaved()).isTrue();
        assertThat(w.days()).extracting(d -> d.date().toString())
                .containsExactly("2026-12-01", "2026-12-02", "2026-12-05"); // 중기 06시 발표 + 4일
        assertThat(w.shortIssuedAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 11, 0).atOffset(ZoneOffset.ofHours(9)));
        assertThat(w.midIssuedAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 6, 0).atOffset(ZoneOffset.ofHours(9)));
        verify(kma).vilageFcst(LocalDateTime.of(2026, 12, 1, 11, 0), 98, 76);
        verify(kma).midLand("11H20000", LocalDateTime.of(2026, 12, 1, 6, 0));
        verify(kma).midTa("11H20201", LocalDateTime.of(2026, 12, 1, 6, 0));
    }

    @Test
    void 같은_발표_시각이면_다시_부르지_않아요() {
        kmaWorks();
        service.teamWeather(1L, 7L);
        clock.now = NOON.plusSeconds(60 * 60); // 13시: 아직 11시 발표
        service.teamWeather(1L, 7L);
        verify(kma, times(1)).vilageFcst(any(), anyInt(), anyInt());

        clock.now = NOON.plusSeconds(2 * 60 * 60 + 15 * 60); // 14시 15분: 14시 발표
        service.teamWeather(1L, 7L);
        verify(kma, times(2)).vilageFcst(any(), anyInt(), anyInt());
    }

    @Test
    void 발표_직후_자료가_없으면_앞_발표로() {
        when(kma.vilageFcst(eq(LocalDateTime.of(2026, 12, 1, 11, 0)), anyInt(), anyInt()))
                .thenThrow(new KmaException(Kind.NO_DATA, "NO_DATA"));
        when(kma.vilageFcst(eq(LocalDateTime.of(2026, 12, 1, 8, 0)), anyInt(), anyInt())).thenReturn(shortItems(TODAY));
        when(kma.midLand(anyString(), any())).thenReturn(land());
        when(kma.midTa(anyString(), any())).thenReturn(ta());

        TeamWeather w = service.teamWeather(1L, 7L);
        assertThat(w.available()).isTrue();
        assertThat(w.shortIssuedAt().getHour()).isEqualTo(8);
    }

    @Test
    void 중기예보는_두_번_앞_발표까지_찾아요() {
        // 2026-12-01 실제로 06시 발표가 오후까지 NO_DATA 였어요
        clock.now = LocalDateTime.of(2026, 12, 1, 19, 0).atZone(KST).toInstant(); // 18시 발표 차례
        when(kma.vilageFcst(any(), anyInt(), anyInt())).thenReturn(shortItems(TODAY));
        KmaException noData = new KmaException(Kind.NO_DATA, "NO_DATA");
        when(kma.midLand(anyString(), eq(LocalDateTime.of(2026, 12, 1, 18, 0)))).thenThrow(noData);
        when(kma.midLand(anyString(), eq(LocalDateTime.of(2026, 12, 1, 6, 0)))).thenThrow(noData);
        when(kma.midLand(anyString(), eq(LocalDateTime.of(2026, 11, 30, 18, 0)))).thenReturn(land());
        when(kma.midTa(anyString(), eq(LocalDateTime.of(2026, 11, 30, 18, 0)))).thenReturn(ta());

        TeamWeather w = service.teamWeather(1L, 7L);
        assertThat(w.message()).isNull();
        assertThat(w.midIssuedAt()).isEqualTo(LocalDateTime.of(2026, 11, 30, 18, 0).atOffset(ZoneOffset.ofHours(9)));
        assertThat(w.days()).extracting(d -> d.date().toString()).contains("2026-12-04"); // 11-30 + 4일
    }

    @Test
    void 중기예보만_실패하면_3일_치와_안내() {
        when(kma.vilageFcst(any(), anyInt(), anyInt())).thenReturn(shortItems(TODAY));
        when(kma.midLand(anyString(), any())).thenThrow(new KmaException(Kind.ERROR, "timeout"));

        TeamWeather w = service.teamWeather(1L, 7L);
        assertThat(w.available()).isTrue();
        assertThat(w.days()).hasSize(1);
        assertThat(w.message()).isEqualTo(WeatherService.MID_MISSING);

        // 실패는 5분 동안만 기억해요
        service.teamWeather(1L, 7L);
        verify(kma, times(1)).midLand(anyString(), any());
        clock.now = NOON.plusSeconds(6 * 60);
        service.teamWeather(1L, 7L);
        verify(kma, times(2)).midLand(anyString(), any());
    }

    @Test
    void 키가_거절되면_안내만() {
        KmaException rejected = new KmaException(Kind.KEY_REJECTED, "SERVICE_KEY_IS_NOT_REGISTERED_ERROR");
        when(kma.vilageFcst(any(), anyInt(), anyInt())).thenThrow(rejected);
        when(kma.midLand(anyString(), any())).thenThrow(rejected);

        TeamWeather w = service.teamWeather(1L, 7L);
        assertThat(w.available()).isFalse();
        assertThat(w.days()).isEmpty();
        assertThat(w.message()).isEqualTo(WeatherService.KEY_REJECTED);
    }

    @Test
    void 키가_없으면_부르지_않고_안내() {
        when(kma.configured()).thenReturn(false);
        when(repo.region(1L)).thenReturn(Optional.empty());

        TeamWeather w = service.teamWeather(1L, 7L);
        assertThat(w.available()).isFalse();
        assertThat(w.message()).isEqualTo(WeatherService.NO_KEY);
        assertThat(w.region().code()).isEqualTo("SEOUL");
        assertThat(w.regionSaved()).isFalse();
        verify(kma, never()).vilageFcst(any(), anyInt(), anyInt());
    }

    @Test
    void 팀원이_아니면_못_봐요() {
        when(team.isMember(1L, 8L)).thenReturn(false);
        org.mockito.Mockito.doThrow(ApiException.forbidden("이 팀의 팀원만 볼 수 있어요."))
                .when(team).requireMember(1L, 8L);
        assertThatThrownBy(() -> service.teamWeather(1L, 8L)).isInstanceOf(ApiException.class);
    }

    @Test
    void 지역은_팀장_관리자만_바꿔요() {
        when(team.canManage(1L, 7L)).thenReturn(false);
        assertThatThrownBy(() -> service.setRegion(1L, 7L, "JEJU"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("FORBIDDEN"));

        when(team.canManage(1L, 7L)).thenReturn(true);
        assertThat(service.setRegion(1L, 7L, "jeju").code()).isEqualTo("JEJU");
        verify(repo).save(1L, WeatherRegion.JEJU);

        assertThatThrownBy(() -> service.setRegion(1L, 7L, "MARS"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("BAD_REQUEST"));
    }

    @Test
    void 발표_시각이_같아도_날짜가_바뀌면_새로_받아요() {
        kmaWorks();
        clock.now = LocalDateTime.of(2026, 12, 1, 23, 30).atZone(KST).toInstant();
        service.teamWeather(1L, 7L);
        // 0시 5분: 발표 시각은 단기 23시·중기 18시 그대로예요
        clock.now = LocalDateTime.of(2026, 12, 2, 0, 5).atZone(KST).toInstant();

        TeamWeather w = service.teamWeather(1L, 7L);

        verify(kma, times(2)).vilageFcst(any(), anyInt(), anyInt());
        assertThat(w.days().get(0).date()).isEqualTo(TODAY.plusDays(1));
    }

    @Test
    void 중기_기온만_없어도_둘_다_앞_발표로() {
        when(kma.vilageFcst(any(), anyInt(), anyInt())).thenReturn(shortItems(TODAY));
        LocalDateTime now = LocalDateTime.of(2026, 12, 1, 6, 0);
        LocalDateTime before = LocalDateTime.of(2026, 11, 30, 18, 0);
        when(kma.midLand(anyString(), any())).thenReturn(land());
        when(kma.midTa(anyString(), eq(now))).thenThrow(new KmaException(Kind.NO_DATA, "NO_DATA"));
        when(kma.midTa(anyString(), eq(before))).thenReturn(ta());

        TeamWeather w = service.teamWeather(1L, 7L);

        assertThat(w.message()).isNull();
        assertThat(w.midIssuedAt()).isEqualTo(before.atOffset(ZoneOffset.ofHours(9)));
        verify(kma).midLand("11H20000", before);
        assertThat(w.days()).filteredOn(d -> d.source().equals("MID")).singleElement()
                .satisfies(d -> assertThat(d.minTemp()).isEqualTo(1));
    }

    @Test
    void 모양이_이상한_응답은_그_예보만_못_쓴_걸로_해요() {
        ObjectNode bad = JSON.createObjectNode();
        bad.put("category", "SKY");
        bad.put("fcstDate", "2026ab01");
        bad.put("fcstTime", "xx00");
        bad.put("fcstValue", "1");
        List<JsonNode> mixed = new ArrayList<>(shortItems(TODAY));
        mixed.add(0, bad);
        when(kma.vilageFcst(any(), anyInt(), anyInt())).thenReturn(mixed, List.of(bad));
        when(kma.midLand(anyString(), any())).thenReturn(land());
        when(kma.midTa(anyString(), any())).thenReturn(ta());

        // 이상한 줄 하나는 건너뛰어요
        assertThat(service.teamWeather(1L, 7L).message()).isNull();

        // 전부 이상하면 단기예보만 실패
        clock.now = NOON.plusSeconds(3 * 60 * 60);
        TeamWeather w = service.teamWeather(1L, 7L);
        assertThat(w.message()).isEqualTo(WeatherService.SHORT_MISSING);
        assertThat(w.available()).isTrue();
    }

    /** 단기예보 호출이 release 를 풀 때까지 안 끝나게 하고, 그 요청을 다른 스레드에서 보내요 */
    private CompletableFuture<TeamWeather> fetchingSlowly(CountDownLatch release) throws InterruptedException {
        CountDownLatch called = new CountDownLatch(1);
        when(kma.vilageFcst(any(), anyInt(), anyInt())).thenAnswer(inv -> {
            called.countDown();
            release.await(10, TimeUnit.SECONDS);
            return shortItems(TODAY.plusDays(1));
        });
        CompletableFuture<TeamWeather> first = CompletableFuture.supplyAsync(() -> service.teamWeather(1L, 7L));
        assertThat(called.await(5, TimeUnit.SECONDS)).isTrue();
        return first;
    }

    @Test
    void 받는_중에_온_요청은_예전_예보에서_오늘부터의_날짜를_바로_받아요() throws Exception {
        kmaWorks();
        service.teamWeather(1L, 7L); // 12/1, 12/2, 12/5
        clock.now = LocalDateTime.of(2026, 12, 2, 12, 0).atZone(KST).toInstant();
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<TeamWeather> first = fetchingSlowly(release);

        TeamWeather second = service.teamWeather(1L, 7L);

        assertThat(first).isNotDone();
        assertThat(second.days()).extracting(d -> d.date().toString()).containsExactly("2026-12-02", "2026-12-05");
        release.countDown();
        first.get(5, TimeUnit.SECONDS);
        verify(kma, times(2)).vilageFcst(any(), anyInt(), anyInt());
    }

    @Test
    void 예전_예보가_없으면_잠깐_기다렸다가_안내하고_기억하지_않아요() throws Exception {
        kmaWorks();
        service.waitLimit = Duration.ofMillis(100);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<TeamWeather> first = fetchingSlowly(release);

        TeamWeather second = service.teamWeather(1L, 7L);

        assertThat(second.available()).isFalse();
        assertThat(second.message()).isEqualTo(WeatherService.KMA_ERROR);
        release.countDown();
        first.get(5, TimeUnit.SECONDS);
        assertThat(service.teamWeather(1L, 7L).available()).isTrue();
        verify(kma, times(1)).vilageFcst(any(), anyInt(), anyInt());
    }

    @Test
    void 예전_예보가_없는_요청은_받아_올_때까지_기다려요() throws Exception {
        kmaWorks();
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<TeamWeather> first = fetchingSlowly(release);
        CompletableFuture<TeamWeather> second = CompletableFuture.supplyAsync(() -> service.teamWeather(1L, 7L));
        Thread.sleep(200);
        assertThat(second).isNotDone();

        release.countDown();

        assertThat(second.get(5, TimeUnit.SECONDS).available()).isTrue();
        first.get(5, TimeUnit.SECONDS);
        verify(kma, times(1)).vilageFcst(any(), anyInt(), anyInt());
    }

    @Test
    void DB_에_칸이_없으면_바꾸기를_막아요() {
        when(team.canManage(1L, 7L)).thenReturn(true);
        when(repo.ready()).thenReturn(false);
        assertThatThrownBy(() -> service.setRegion(1L, 7L, "JEJU"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("V43"));
        verify(repo, never()).save(any(Long.class), any());
    }

    @Test
    void 앞_발표로_받은_쪽만_15분_뒤에_다시_불러요() {
        kmaWorks();
        LocalDateTime base = LocalDateTime.of(2026, 12, 1, 11, 0);
        when(kma.vilageFcst(eq(base), anyInt(), anyInt())).thenThrow(new KmaException(KmaException.Kind.NO_DATA, "아직"));

        assertThat(service.forecast(WeatherRegion.BUSAN).shortIssued()).isEqualTo(base.minusHours(3));
        service.forecast(WeatherRegion.BUSAN); // 15분 안에는 그대로
        verify(kma, times(1)).vilageFcst(eq(base), anyInt(), anyInt());

        clock.now = NOON.plusSeconds(15 * 60 + 1);
        org.mockito.Mockito.doReturn(shortItems(TODAY)).when(kma).vilageFcst(eq(base), anyInt(), anyInt());
        assertThat(service.forecast(WeatherRegion.BUSAN).shortIssued()).isEqualTo(base);
        verify(kma, times(1)).midLand(anyString(), any()); // 잘 받은 중기예보는 다시 부르지 않아요
    }

    @Test
    void 다시_부르다_실패하면_받아_둔_예보를_계속_써요() {
        kmaWorks();
        LocalDateTime base = LocalDateTime.of(2026, 12, 1, 11, 0);
        when(kma.vilageFcst(eq(base), anyInt(), anyInt())).thenThrow(new KmaException(KmaException.Kind.NO_DATA, "아직"));
        service.forecast(WeatherRegion.BUSAN);

        clock.now = NOON.plusSeconds(15 * 60 + 1);
        org.mockito.Mockito.doThrow(new KmaException(KmaException.Kind.ERROR, "timeout")).when(kma).vilageFcst(any(), anyInt(), anyInt());
        var f = service.forecast(WeatherRegion.BUSAN);
        assertThat(f.message()).isNull();
        assertThat(f.shortIssued()).isEqualTo(base.minusHours(3));
    }
}
