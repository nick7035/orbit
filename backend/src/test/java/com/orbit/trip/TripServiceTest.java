package com.orbit.trip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.error.BusinessException;

/** 여행 템플릿 규칙 (DB 없이 Mockito) */
class TripServiceTest {

    private static final long TEAM = 7L;
    private static final long ME = 1L;

    private TripRepository repo;
    private PlaceRepository places;
    private TeamLookup team;
    private StorageService storage;
    private TripService service;

    @BeforeEach
    void setUp() {
        repo = mock(TripRepository.class);
        places = mock(PlaceRepository.class);
        team = mock(TeamLookup.class);
        // 2026-12-02 10:00 (한국)
        Clock clock = Clock.fixed(Instant.parse("2026-12-02T01:00:00Z"), ZoneId.of("Asia/Seoul"));
        storage = mock(StorageService.class);
        service = new TripService(repo, places, team, storage, clock);
        when(repo.ready()).thenReturn(true);
        when(repo.teamTemplate(TEAM)).thenReturn("TRAVEL");
        when(team.canManage(TEAM, ME)).thenReturn(true);
        when(repo.info(TEAM)).thenReturn(new TripRepository.InfoRow(TEAM, "강릉", "GANGWON_EAST",
                LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 22), 500_000, null, null, true));
    }

    @Test
    void 표가_없으면_여행_기능만_안내와_함께_막는다() {
        when(repo.ready()).thenReturn(false);

        assertThatThrownBy(() -> service.schedule(TEAM, ME))
                .isInstanceOf(ApiException.class).hasMessage(TripService.NOT_READY);
    }

    @Test
    void 여행_팀이_아니면_쓸_수_없다() {
        when(repo.teamTemplate(TEAM)).thenReturn("DEV");

        assertThatThrownBy(() -> service.expenses(TEAM, ME))
                .isInstanceOf(ApiException.class).hasMessage(TripService.NOT_TRAVEL);
    }

    @Test
    void 돌아오는_날이_떠나는_날보다_앞이면_거부한다() {
        var req = new TripDtos.InfoRequest("부산", "BUSAN", LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 9), 0L);

        assertThatThrownBy(() -> service.updateInfo(TEAM, ME, req)).isInstanceOf(BusinessException.class);
        verify(repo, never()).updateInfo(anyLong(), any(), any(), any(), any(), anyLong());
    }

    @Test
    void 돌아오는_날만_정하면_떠나는_날도_정해_달라고_한다() {
        var req = new TripDtos.InfoRequest("부산", "BUSAN", null, LocalDate.of(2026, 12, 9), 0L);

        assertThatThrownBy(() -> service.updateInfo(TEAM, ME, req))
                .isInstanceOf(BusinessException.class).hasMessage("떠나는 날도 정해 주세요");
        verify(repo, never()).updateInfo(anyLong(), any(), any(), any(), any(), anyLong());
    }

    @Test
    void 담당자가_팀을_나갔어도_챙김은_표시할_수_있고_새로_정할_때만_확인한다() {
        when(repo.packingItem(TEAM, 3)).thenReturn(java.util.Optional.of(
                new TripDtos.PackingItem(3, "ETC", "우산", false, 99L, "나간 사람", false, java.util.List.of())));

        service.patchPacking(TEAM, ME, 3, new TripDtos.PackingPatch(true, null, false));
        verify(repo).updatePacking(TEAM, 3, true, 99L);

        assertThatThrownBy(() -> service.patchPacking(TEAM, ME, 3, new TripDtos.PackingPatch(null, 98L, false)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void 대표_사진_저장이_롤백되면_새_파일을_지운다() {
        when(storage.save(any())).thenReturn(new StorageService.StoredObject("new-cover", 12));
        var file = new org.springframework.mock.web.MockMultipartFile("file", "a.png", "image/png",
                new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0});
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.uploadCover(TEAM, ME, file);
            verify(storage, never()).deleteQuietly("new-cover");

            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

            verify(storage).deleteQuietly("new-cover");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 모르는_지역은_거부한다() {
        var req = new TripDtos.InfoRequest("도쿄", "TOKYO", null, null, 0L);

        assertThatThrownBy(() -> service.updateInfo(TEAM, ME, req)).isInstanceOf(BusinessException.class);
    }

    @Test
    void 여행_정보는_팀장_관리자만_바꾼다() {
        when(team.canManage(TEAM, ME)).thenReturn(false);
        var req = new TripDtos.InfoRequest("부산", "BUSAN", null, null, 0L);

        assertThatThrownBy(() -> service.updateInfo(TEAM, ME, req)).isInstanceOf(ApiException.class);
    }

    @Test
    void 순서_바꾸기는_그_날의_일정을_빠짐없이_보내야_한다() {
        LocalDate day = LocalDate.of(2026, 12, 20);
        when(repo.scheduleIdsOfDay(TEAM, day)).thenReturn(List.of(1L, 2L, 3L));

        assertThatThrownBy(() -> service.reorder(TEAM, ME, new TripDtos.OrderRequest(day, List.of(3L, 1L))))
                .isInstanceOf(ApiException.class);

        service.reorder(TEAM, ME, new TripDtos.OrderRequest(day, List.of(3L, 1L, 2L)));
        verify(repo).setSchedulePosition(TEAM, 3L, 1);
        verify(repo).setSchedulePosition(TEAM, 1L, 2);
        verify(repo).setSchedulePosition(TEAM, 2L, 3);
    }

    @Test
    void 낸_사람은_팀원이어야_한다() {
        when(team.isMember(TEAM, 99L)).thenReturn(false);
        var req = new TripDtos.ExpenseRequest(LocalDate.of(2026, 12, 20), "FOOD", "점심", 12000L, 99L, null);

        assertThatThrownBy(() -> service.addExpense(TEAM, ME, req)).isInstanceOf(BusinessException.class);
        verify(repo, never()).insertExpense(anyLong(), anyLong(), any());
    }

    @Test
    void 예상_경비는_항목별로_더해_예산과_비교한다() {
        when(repo.estimatesReady()).thenReturn(true);
        when(repo.spent(TEAM)).thenReturn(30_000L);
        when(repo.estimates(TEAM)).thenReturn(List.of(
                new TripDtos.Estimate(1, "TRANSPORT", "KTX 왕복", 240_000, null),
                new TripDtos.Estimate(2, "STAY", "펜션 2박", 300_000, null),
                new TripDtos.Estimate(3, "TRANSPORT", "택시", 20_000, null)));

        TripDtos.Estimates e = service.estimates(TEAM, ME);

        assertThat(e.ready()).isTrue();
        assertThat(e.total()).isEqualTo(560_000);
        assertThat(e.remaining()).isEqualTo(-60_000);
        assertThat(e.spent()).isEqualTo(30_000);
        assertThat(e.byCategory()).filteredOn(a -> a.key().equals("TRANSPORT"))
                .singleElement().extracting(TripDtos.Amount::amount).isEqualTo(260_000L);
    }

    @Test
    void 예상_경비_표가_없으면_목록은_비고_추가는_안내와_함께_막는다() {
        when(repo.estimatesReady()).thenReturn(false);

        TripDtos.Estimates e = service.estimates(TEAM, ME);
        assertThat(e.ready()).isFalse();
        assertThat(e.items()).isEmpty();
        verify(repo, never()).estimates(anyLong());

        var req = new TripDtos.EstimateRequest("FOOD", "식비", 100_000L, null);
        assertThatThrownBy(() -> service.addEstimate(TEAM, ME, req))
                .isInstanceOf(ApiException.class).hasMessage(TripService.ESTIMATE_NOT_READY);
        verify(repo, never()).insertEstimate(anyLong(), anyLong(), any());
    }

    @Test
    void 모르는_경비_항목은_거부한다() {
        var req = new TripDtos.ExpenseRequest(LocalDate.of(2026, 12, 20), "CASINO", "x", 1L, null, null);

        assertThatThrownBy(() -> service.addExpense(TEAM, ME, req)).isInstanceOf(BusinessException.class);
    }

    @Test
    void 경비_합계는_항목_날짜_낸_사람별로_나눈다() {
        List<TripDtos.Expense> items = List.of(
                new TripDtos.Expense(1, LocalDate.of(2026, 12, 21), "FOOD", "저녁", 40_000, 2L, "민지", null),
                new TripDtos.Expense(2, LocalDate.of(2026, 12, 20), "TRANSPORT", "KTX", 120_000, 1L, "지훈", null),
                new TripDtos.Expense(3, LocalDate.of(2026, 12, 20), "FOOD", "점심", 20_000, 2L, "민지", null));

        TripDtos.ExpenseSummary s = TripService.summarize(150_000, items);

        assertThat(s.total()).isEqualTo(180_000);
        assertThat(s.remaining()).isEqualTo(-30_000);
        assertThat(s.byCategory()).extracting(TripDtos.Amount::key)
                .containsExactly("TRANSPORT", "STAY", "FOOD", "SIGHT", "SHOPPING", "ETC");
        assertThat(s.byCategory().get(2).amount()).isEqualTo(60_000);
        assertThat(s.byDay()).extracting(TripDtos.Amount::key).containsExactly("2026-12-20", "2026-12-21");
        assertThat(s.byDay().get(0).amount()).isEqualTo(140_000);
        assertThat(s.byPayer()).extracting(TripDtos.Amount::label).containsExactly("지훈", "민지");
    }

    @Test
    void 대시보드는_떠나기까지_남은_날과_여행_기간을_센다() {
        when(repo.packing(TEAM)).thenReturn(List.of());
        when(repo.schedule(TEAM)).thenReturn(List.of(
                new TripDtos.ScheduleItem(1, LocalDate.of(2026, 12, 20), 1, null, null, "출발", null, null, "NORMAL",
                        null, false)));
        when(team.members(TEAM)).thenReturn(List.of());

        TripDtos.Dashboard d = service.dashboard(TEAM, ME);

        assertThat(d.phase()).isEqualTo("BEFORE");
        assertThat(d.days()).isEqualTo(18);
        assertThat(d.tripDays()).isEqualTo(3);
        assertThat(d.upcomingDay()).isEqualTo(LocalDate.of(2026, 12, 20));
        assertThat(d.upcoming()).hasSize(1);
    }

    @Test
    void 여행_중이면_오늘_일정을_보여_준다() {
        var items = List.of(
                new TripDtos.ScheduleItem(1, LocalDate.of(2026, 12, 1), 1, null, null, "a", null, null, "NORMAL", null,
                        true),
                new TripDtos.ScheduleItem(2, LocalDate.of(2026, 12, 3), 1, null, null, "b", null, null, "NORMAL", null,
                        false));

        assertThat(TripService.pickUpcomingDay(items, LocalDate.of(2026, 12, 2), "DURING", LocalDate.of(2026, 12, 1)))
                .isEqualTo(LocalDate.of(2026, 12, 2));
        assertThat(TripService.pickUpcomingDay(items, LocalDate.of(2026, 12, 2), "BEFORE", LocalDate.of(2026, 12, 1)))
                .isEqualTo(LocalDate.of(2026, 12, 3));
        assertThat(TripService.pickUpcomingDay(List.of(), LocalDate.of(2026, 12, 2), "BEFORE", null)).isNull();
    }

    @Test
    void 기본_준비물은_처음_한_번만_넣는다() {
        when(repo.packing(TEAM)).thenReturn(List.of(
                new TripDtos.PackingItem(1, "DOCS", "신분증", true, null, null),
                new TripDtos.PackingItem(2, "ETC", "우산", false, null, null)));

        TripDtos.Packing p = service.packing(TEAM, ME);

        verify(repo).seedPackingOnce(eq(TEAM), eq(TripCodes.DEFAULT_PACKING));
        assertThat(p.doneCount()).isEqualTo(1);
        assertThat(p.total()).isEqualTo(2);
    }

    private static final long FRIEND = 2L;
    private static final long LEFT = 9L;

    private void personalSetup() {
        when(repo.v2Ready()).thenReturn(true);
        when(team.members(TEAM)).thenReturn(List.of(new TeamLookup.UserBrief(ME, "서연", null),
                new TeamLookup.UserBrief(FRIEND, "도윤", null)));
        var id = new TripDtos.PackingItem(1, "DOCS", "신분증", false, null, null, true, List.of());
        var umbrella = new TripDtos.PackingItem(2, "ETC", "우산", true, null, null);
        when(repo.packing(TEAM)).thenReturn(List.of(id, umbrella));
        when(repo.packingItem(TEAM, 1)).thenReturn(Optional.of(id));
        when(repo.packingItem(TEAM, 2)).thenReturn(Optional.of(umbrella));
    }

    @Test
    void 각자_챙기기는_내가_챙겼는지만_세고_나간_팀원은_빼고_보여준다() {
        personalSetup();
        when(repo.packingChecks(TEAM)).thenReturn(java.util.Map.of(1L, List.of(FRIEND, LEFT)));

        TripDtos.Packing p = service.packing(TEAM, ME);

        TripDtos.PackingItem id = p.items().get(0);
        assertThat(id.personal()).isTrue();
        assertThat(id.done()).isFalse(); // 도윤은 챙겼지만 나는 아직
        assertThat(id.checkedBy()).containsExactly(FRIEND);
        assertThat(id.assigneeId()).isNull();
        assertThat(p.doneCount()).isEqualTo(1); // 우산만
        assertThat(p.personalReady()).isTrue();
    }

    @Test
    void 각자_챙기기_체크는_내_기록만_바꾼다() {
        personalSetup();

        service.patchPacking(TEAM, ME, 1, new TripDtos.PackingPatch(true, null, false));

        verify(repo).setPackingCheck(1, ME, true);
        verify(repo, never()).updatePacking(anyLong(), anyLong(), anyBoolean(), any());
    }

    @Test
    void 각자_챙기기에는_담당자를_정할_수_없다() {
        personalSetup();

        assertThatThrownBy(() -> service.patchPacking(TEAM, ME, 1, new TripDtos.PackingPatch(null, FRIEND, false)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.addPacking(TEAM, ME, new TripDtos.PackingRequest("DOCS", "여권", FRIEND, true)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void 함께에서_각자로_바꾸면_챙김과_담당자를_비운다() {
        personalSetup();

        service.patchPacking(TEAM, ME, 2, new TripDtos.PackingPatch(null, null, false, true));

        verify(repo).setPackingPersonal(TEAM, 2, true);
    }

    @Test
    void 나간_팀원이_담당자인_준비물도_체크는_된다() {
        var tent = new TripDtos.PackingItem(3, "ETC", "텐트", false, LEFT, null);
        when(repo.packing(TEAM)).thenReturn(List.of(tent));
        when(repo.packingItem(TEAM, 3)).thenReturn(Optional.of(tent));

        service.patchPacking(TEAM, ME, 3, new TripDtos.PackingPatch(true, null, false));
        verify(repo).updatePacking(TEAM, 3, true, LEFT);

        // 나간 팀원을 새 담당자로 고르는 건 여전히 막아요
        var hat = new TripDtos.PackingItem(4, "ETC", "모자", false, null, null);
        when(repo.packingItem(TEAM, 4)).thenReturn(Optional.of(hat));
        assertThatThrownBy(() -> service.patchPacking(TEAM, ME, 4, new TripDtos.PackingPatch(null, LEFT, false)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void 나간_팀원이_낸_지출도_낸_사람을_그대로_두면_고칠_수_있다() {
        when(repo.expensePaidBy(TEAM, 5)).thenReturn(Optional.of(Optional.of(LEFT)));
        var keep = new TripDtos.ExpenseRequest(java.time.LocalDate.of(2026, 12, 20), "FOOD", "점심 (고침)", 12000L, LEFT, null);

        service.updateExpense(TEAM, ME, 5, keep);
        verify(repo).updateExpense(TEAM, 5, keep);

        // 다른 나간 팀원으로 바꾸는 건 막아요
        var other = new TripDtos.ExpenseRequest(java.time.LocalDate.of(2026, 12, 20), "FOOD", "점심", 12000L, 77L, null);
        assertThatThrownBy(() -> service.updateExpense(TEAM, ME, 5, other)).isInstanceOf(BusinessException.class);
    }

    @Test
    void 없는_지출을_고치면_404() {
        when(repo.expensePaidBy(TEAM, 6)).thenReturn(Optional.empty());
        var req = new TripDtos.ExpenseRequest(java.time.LocalDate.of(2026, 12, 20), "FOOD", "점심", 1000L, null, null);

        assertThatThrownBy(() -> service.updateExpense(TEAM, ME, 6, req)).isInstanceOf(ApiException.class);
    }

    @Test
    void V60_전에는_각자_챙기기를_만들_수_없다() {
        when(repo.v2Ready()).thenReturn(false);

        assertThatThrownBy(() -> service.addPacking(TEAM, ME, new TripDtos.PackingRequest("DOCS", "여권", null, true)))
                .isInstanceOf(ApiException.class);
        verify(repo, never()).insertPacking(anyLong(), anyString(), anyString(), any(), anyBoolean());
    }

    @Test
    void 기본_준비물은_모두_함께_챙기기로_넣는다() {
        assertThat(TripCodes.DEFAULT_PACKING).allSatisfy(i -> assertThat(i).hasSize(2));
    }

    @Test
    void 준비물을_불러올_때_예전_각자_챙기기를_함께_챙기기로_바꾼_뒤_읽는다() {
        personalSetup();

        service.packing(TEAM, ME);

        var order = org.mockito.Mockito.inOrder(repo);
        order.verify(repo).sharePersonalPacking(TEAM);
        order.verify(repo).packing(TEAM);
    }

    @Test
    void 일정을_불러올_때_한국_시간_지금_기준으로_자동_완료를_적용한다() {
        service.schedule(TEAM, ME);

        // 시계: 2026-12-02 10:00 (한국)
        verify(repo).autoComplete(TEAM, LocalDate.of(2026, 12, 2), java.time.LocalDateTime.of(2026, 12, 2, 10, 0));
    }

    @Test
    void 자동_완료_스위치는_팀장_관리자만_바꾼다() {
        when(repo.v2Ready()).thenReturn(true);
        when(team.canManage(TEAM, 2L)).thenReturn(false);

        assertThatThrownBy(() -> service.setAutoDone(TEAM, 2L, true)).isInstanceOf(ApiException.class);
        verify(repo, never()).setAutoDone(anyLong(), anyBoolean());

        service.setAutoDone(TEAM, ME, true);
        verify(repo).setAutoDone(TEAM, true);
        verify(repo).autoComplete(eq(TEAM), any(), any());
    }

    @Test
    void V60_전에는_자동_완료를_켤_수_없다() {
        when(repo.v2Ready()).thenReturn(false);

        assertThatThrownBy(() -> service.setAutoDone(TEAM, ME, true)).isInstanceOf(ApiException.class);
        verify(repo, never()).setAutoDone(anyLong(), anyBoolean());
    }

    @Test
    void 지난_시간에도_일정을_넣을_수_있다() {
        // 시계: 2026-12-02 10:00 (한국), 여행 중
        when(repo.info(TEAM)).thenReturn(new TripRepository.InfoRow(TEAM, "강릉", "GANGWON_EAST",
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3), 0, null, null, true));
        var yesterday = new TripDtos.ScheduleRequest(LocalDate.of(2026, 12, 1), java.time.LocalTime.of(9, 0), 30, "어제", "카페", null, null, null);
        when(repo.insertSchedule(anyLong(), anyLong(), any(), anyString())).thenReturn(50L);
        when(repo.scheduleItem(TEAM, 50L)).thenReturn(Optional.of(mock(TripDtos.ScheduleItem.class)));

        service.addSchedule(TEAM, ME, yesterday);

        verify(repo).insertSchedule(eq(TEAM), eq(ME), eq(yesterday), anyString());
    }

    @Test
    void 사진은_파일_앞부분으로_확인한다() {
        assertThat(TripService.sniff(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0})).isEqualTo("image/jpeg");
        assertThat(TripService.sniff("<svg xmlns=".getBytes())).isNull();
    }

    @Test
    void 저장한_장소가_아니면_일정에_연결하지_않는다() {
        when(repo.placeExists(TEAM, 5L)).thenReturn(false);
        var req = new TripDtos.ScheduleRequest(LocalDate.of(2026, 12, 20), null, 60, "카페", null, 5L, null, null);

        assertThatThrownBy(() -> service.addSchedule(TEAM, ME, req)).isInstanceOf(BusinessException.class);
        verify(repo, never()).insertSchedule(anyLong(), anyLong(), any(), anyString());
    }

    @Test
    void 일정이_없으면_찾을_수_없다() {
        when(repo.scheduleItem(TEAM, 9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.setScheduleDone(TEAM, ME, 9L, true)).isInstanceOf(ApiException.class);
        verify(repo, never()).setScheduleDone(anyLong(), anyLong(), anyBoolean());
    }

    // ── 일정 시간 겹침 ──

    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);

    private static TripDtos.ScheduleItem stop(long id, String start, Integer minutes, String kind, String title) {
        return new TripDtos.ScheduleItem(id, DAY, (int) id, start == null ? null : LocalTime.parse(start), minutes, title,
                null, null, kind, null, false);
    }

    private static TripDtos.ScheduleRequest at(String start, Integer minutes, String kind) {
        return new TripDtos.ScheduleRequest(DAY, start == null ? null : LocalTime.parse(start), minutes, "새 일정", null,
                null, kind, null);
    }

    @Test
    void 이미_있는_시간대에는_일정을_넣을_수_없다() {
        when(repo.scheduleOfDay(TEAM, DAY)).thenReturn(List.of(stop(1, "08:00", 300, "NORMAL", "서울 > 부산으로 출발")));

        assertThatThrownBy(() -> service.addSchedule(TEAM, ME, at("11:00", 60, null)))
                .isInstanceOf(ApiException.class)
                .hasMessage("이 시간(11:00~12:00)은 '서울 > 부산으로 출발'(08:00~13:00) 일정과 겹쳐요. 시간을 바꾸거나 한 일정으로 합쳐 주세요.");
        verify(repo).lockScheduleDay(TEAM, DAY);
        verify(repo, never()).insertSchedule(anyLong(), anyLong(), any(), anyString());
    }

    @Test
    void 끝나는_시각에_시작하는_일정은_겹치지_않는다() {
        when(repo.scheduleOfDay(TEAM, DAY)).thenReturn(List.of(stop(1, "08:00", 300, "NORMAL", "출발")));
        when(repo.insertSchedule(eq(TEAM), eq(ME), any(), eq("NORMAL"))).thenReturn(2L);
        when(repo.scheduleItem(TEAM, 2L)).thenReturn(Optional.of(stop(2, "13:00", 60, "NORMAL", "점심")));

        service.addSchedule(TEAM, ME, at("13:00", 60, null));
        verify(repo).insertSchedule(eq(TEAM), eq(ME), any(), eq("NORMAL"));
    }

    @Test
    void 체크인_체크아웃과_시간이_없는_일정은_겹쳐도_된다() {
        var day = List.of(stop(1, "14:00", 180, "NORMAL", "해운대 산책"), stop(2, "15:00", null, "CHECK_IN", "체크인"));

        assertThat(TripService.firstOverlap(day, null, LocalTime.parse("15:00"), null)).isNull(); // 산책은 소요 시간이 있고 이건 없어요
        assertThat(TripService.checksOverlap("CHECK_IN", LocalTime.parse("15:00"))).isFalse();
        assertThat(TripService.checksOverlap("NORMAL", null)).isFalse();
    }

    @Test
    void 소요_시간이_없으면_시작_시간이_같을_때만_겹친다() {
        assertThat(TripService.overlaps(LocalTime.parse("10:00"), null, LocalTime.parse("10:00"), 60)).isTrue();
        assertThat(TripService.overlaps(LocalTime.parse("10:30"), null, LocalTime.parse("10:00"), 60)).isFalse();
        assertThat(TripService.overlaps(LocalTime.parse("10:30"), 30, LocalTime.parse("10:00"), 60)).isTrue();
        // 자정을 넘기는 일정은 그날 24:00 까지만
        assertThat(TripService.overlaps(LocalTime.parse("23:00"), 180, LocalTime.parse("00:30"), 60)).isFalse();
    }

    @Test
    void 일정을_고칠_때_자기_자신과는_겹치지_않는다() {
        var mine = stop(1, "10:00", 60, "NORMAL", "카페");
        when(repo.scheduleItem(TEAM, 1L)).thenReturn(Optional.of(mine));
        when(repo.scheduleOfDay(TEAM, DAY)).thenReturn(List.of(mine));

        service.updateSchedule(TEAM, ME, 1L, at("10:30", 60, "NORMAL"));
        verify(repo).updateSchedule(eq(TEAM), eq(1L), any(), eq("NORMAL"), eq(false));
    }

    // ── 장소를 함께 보내는 일정 ──

    private static PlaceDtos.SaveRequest kakaoPlace(String source) {
        return new PlaceDtos.SaveRequest(source, "123", "SIGHT", "오죽헌", null, null, null, null, 37.77, 128.88, null,
                null);
    }

    private static TripDtos.ScheduleRequest withPlace(String start, Long placeId, PlaceDtos.SaveRequest place) {
        return new TripDtos.ScheduleRequest(DAY, LocalTime.parse(start), 60, "오죽헌", "오죽헌", placeId, null, null, null,
                place);
    }

    @Test
    void 장소를_보내면_일정용으로_저장한_id_로_넣고_함께_온_placeId_는_무시한다() {
        var place = kakaoPlace("KAKAO");
        when(places.saveForSchedule(TEAM, ME, place)).thenReturn(42L);
        when(repo.insertSchedule(anyLong(), anyLong(), any(), anyString())).thenReturn(50L);
        when(repo.scheduleItem(TEAM, 50L)).thenReturn(Optional.of(stop(50, "10:00", 60, "NORMAL", "오죽헌")));

        service.addSchedule(TEAM, ME, withPlace("10:00", 999L, place));

        verify(repo).insertSchedule(eq(TEAM), eq(ME), eq(withPlace("10:00", 42L, null)), eq("NORMAL"));
        verify(repo, never()).placeExists(anyLong(), anyLong());
        verify(places, never()).save(anyLong(), anyLong(), any());
    }

    @Test
    void 일정에_넣은_곳은_가고_싶은_곳에서_빠진다() {
        var place = kakaoPlace("KAKAO");
        when(places.saveForSchedule(TEAM, ME, place)).thenReturn(42L);
        when(places.favoriteReady()).thenReturn(true);
        when(repo.insertSchedule(anyLong(), anyLong(), any(), anyString())).thenReturn(50L);
        when(repo.scheduleItem(TEAM, 50L)).thenReturn(Optional.of(stop(50, "10:00", 60, "NORMAL", "오죽헌")));

        service.addSchedule(TEAM, ME, withPlace("10:00", null, place));

        verify(places).unfavorite(TEAM, 42L);
    }

    @Test
    void 즐겨찾기_칸이_없는_DB_에서는_일정에_넣어도_장소를_지우지_않는다() {
        var place = kakaoPlace("KAKAO");
        when(places.saveForSchedule(TEAM, ME, place)).thenReturn(42L);
        when(repo.insertSchedule(anyLong(), anyLong(), any(), anyString())).thenReturn(50L);
        when(repo.scheduleItem(TEAM, 50L)).thenReturn(Optional.of(stop(50, "10:00", 60, "NORMAL", "오죽헌")));

        service.addSchedule(TEAM, ME, withPlace("10:00", null, place));

        verify(places, never()).unfavorite(anyLong(), anyLong());
    }

    @Test
    void 시간이_겹치면_장소를_저장하지_않는다() {
        when(repo.scheduleOfDay(TEAM, DAY)).thenReturn(List.of(stop(1, "10:00", 60, "NORMAL", "카페")));

        assertThatThrownBy(() -> service.addSchedule(TEAM, ME, withPlace("10:30", null, kakaoPlace("KAKAO"))))
                .isInstanceOf(ApiException.class);
        verify(places, never()).saveForSchedule(anyLong(), anyLong(), any());
    }

    @Test
    void 카카오가_아닌_장소는_거절하고_저장하지_않는다() {
        assertThatThrownBy(() -> service.addSchedule(TEAM, ME, withPlace("10:00", null, kakaoPlace("NAVER"))))
                .isInstanceOf(BusinessException.class);
        verify(places, never()).saveForSchedule(anyLong(), anyLong(), any());
        verify(repo, never()).insertSchedule(anyLong(), anyLong(), any(), anyString());
    }

    @Test
    void 일정을_고칠_때도_보낸_장소를_일정용으로_저장해_연결한다() {
        var place = kakaoPlace("KAKAO");
        when(repo.scheduleItem(TEAM, 1L)).thenReturn(Optional.of(stop(1, "10:00", 60, "NORMAL", "카페")));
        when(places.saveForSchedule(TEAM, ME, place)).thenReturn(42L);

        service.updateSchedule(TEAM, ME, 1L, withPlace("10:00", 999L, place));

        verify(repo).updateSchedule(eq(TEAM), eq(1L), eq(withPlace("10:00", 42L, null)), eq("NORMAL"), eq(false));
        verify(repo, never()).placeExists(anyLong(), anyLong());
    }

    @Test
    void 일정을_고칠_때_겹치거나_카카오가_아니면_장소를_저장하지_않는다() {
        when(repo.scheduleItem(TEAM, 1L)).thenReturn(Optional.of(stop(1, "08:00", 60, "NORMAL", "카페")));
        when(repo.scheduleOfDay(TEAM, DAY)).thenReturn(List.of(stop(2, "10:00", 60, "NORMAL", "점심")));

        assertThatThrownBy(() -> service.updateSchedule(TEAM, ME, 1L, withPlace("10:30", null, kakaoPlace("KAKAO"))))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.updateSchedule(TEAM, ME, 1L, withPlace("15:00", null, kakaoPlace("NAVER"))))
                .isInstanceOf(BusinessException.class);
        verify(places, never()).saveForSchedule(anyLong(), anyLong(), any());
    }

    @Test
    void 없는_일정을_고치면_장소를_저장하지_않는다() {
        when(repo.scheduleItem(TEAM, 9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateSchedule(TEAM, ME, 9L, withPlace("10:00", null, kakaoPlace("KAKAO"))))
                .isInstanceOf(ApiException.class);
        verify(places, never()).saveForSchedule(anyLong(), anyLong(), any());
    }

    @Test
    void 대시보드의_장소_수는_즐겨찾기_수() {
        when(repo.packing(TEAM)).thenReturn(List.of());
        when(repo.schedule(TEAM)).thenReturn(List.of());
        when(team.members(TEAM)).thenReturn(List.of());
        when(places.count(TEAM)).thenReturn(3);

        assertThat(service.dashboard(TEAM, ME).placeCount()).isEqualTo(3);
    }

    // ── 여러 사람이 함께 고칠 때 ──

    private static final LocalDate DAY1 = LocalDate.of(2026, 12, 20);

    private static TripDtos.ScheduleItem stop(long id, LocalDate day, int hour, String memo) {
        return new TripDtos.ScheduleItem(id, day, 1, java.time.LocalTime.of(hour, 0), 60, "점심", "순두부", 9L,
                "NORMAL", memo, false, false, "식사");
    }

    private static TripDtos.ScheduleRequest value(LocalDate day, int hour, String memo) {
        return new TripDtos.ScheduleRequest(day, java.time.LocalTime.of(hour, 0), 60, "옛 이름", "옛 장소", null,
                "NORMAL", memo, "옛 종류");
    }

    @Test
    void 바뀐_칸만_고치면_그_사이_팀원이_바꾼_시간과_장소는_그대로다() {
        when(repo.scheduleItem(TEAM, 5)).thenReturn(Optional.of(stop(5, DAY1, 15, null)));

        // 화면은 옛 시간(10시)을 들고 있지만 메모만 바꿨어요
        service.patchSchedule(TEAM, ME, 5, new TripDtos.SchedulePatch(java.util.Set.of("memo"), value(DAY1, 10, "예약함")));

        var saved = org.mockito.ArgumentCaptor.forClass(TripDtos.ScheduleRequest.class);
        verify(repo).updateSchedule(eq(TEAM), eq(5L), saved.capture(), eq("NORMAL"), eq(false));
        assertThat(saved.getValue().startTime()).isEqualTo(java.time.LocalTime.of(15, 0));
        assertThat(saved.getValue().title()).isEqualTo("점심");
        assertThat(saved.getValue().placeId()).isEqualTo(9L);
        assertThat(saved.getValue().kindLabel()).isEqualTo("식사");
        assertThat(saved.getValue().memo()).isEqualTo("예약함");
        verify(repo).lockScheduleItem(TEAM, 5);
    }

    @Test
    void 모르는_칸은_받지_않는다() {
        assertThatThrownBy(() -> service.patchSchedule(TEAM, ME, 5,
                new TripDtos.SchedulePatch(java.util.Set.of("done"), value(DAY1, 10, null)))).isInstanceOf(BusinessException.class);
    }

    @Test
    void 이미_겹쳐_있는_일정도_메모는_쓸_수_있고_시간을_바꾸면_겹침을_본다() {
        when(repo.scheduleItem(TEAM, 5)).thenReturn(Optional.of(stop(5, DAY1, 10, null)));
        when(repo.scheduleOfDay(TEAM, DAY1)).thenReturn(List.of(stop(5, DAY1, 10, null), stop(6, DAY1, 10, null)));

        service.patchSchedule(TEAM, ME, 5, new TripDtos.SchedulePatch(java.util.Set.of("memo"), value(DAY1, 10, "메모")));
        verify(repo).updateSchedule(eq(TEAM), eq(5L), any(), anyString(), eq(false));

        var longer = new TripDtos.ScheduleRequest(DAY1, null, 90, "점심", null, null, null, null);
        assertThatThrownBy(() -> service.patchSchedule(TEAM, ME, 5,
                new TripDtos.SchedulePatch(java.util.Set.of("durationMinutes"), longer)))
                .isInstanceOf(ApiException.class).hasMessageContaining("겹쳐요");
    }

    @Test
    void 여행_기간_밖에는_새로_넣거나_옮길_수_없지만_밖에_남은_일정은_고칠_수_있다() {
        LocalDate outside = LocalDate.of(2026, 12, 25);
        assertThatThrownBy(() -> service.addSchedule(TEAM, ME, value(outside, 10, null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("여행 기간(12월 20일~12월 22일)");

        when(repo.scheduleItem(TEAM, 5)).thenReturn(Optional.of(stop(5, DAY1, 10, null)));
        assertThatThrownBy(() -> service.updateSchedule(TEAM, ME, 5, value(outside, 10, null)))
                .isInstanceOf(BusinessException.class);

        when(repo.scheduleItem(TEAM, 6)).thenReturn(Optional.of(stop(6, outside, 10, null)));
        service.patchSchedule(TEAM, ME, 6, new TripDtos.SchedulePatch(java.util.Set.of("memo"), value(outside, 10, "메모")));
        verify(repo).updateSchedule(eq(TEAM), eq(6L), any(), anyString(), eq(false));
    }

    @Test
    void 체크아웃은_같은_날이면_체크인보다_뒤여야_한다() {
        var in = new TripDtos.ScheduleRequest(DAY1, java.time.LocalTime.of(15, 0), null, "호텔 체크인", "호텔", null, "CHECK_IN", null);
        var early = new TripDtos.ScheduleRequest(DAY1, java.time.LocalTime.of(11, 0), null, "호텔 체크아웃", "호텔", null, "CHECK_OUT", null);

        assertThatThrownBy(() -> service.addStay(TEAM, ME, new TripDtos.StayRequest(in, early)))
                .isInstanceOf(BusinessException.class).hasMessage("체크아웃은 체크인보다 뒤여야 해요");
        verify(repo, never()).insertSchedule(anyLong(), anyLong(), any(), anyString());
    }

    @Test
    void 지출을_여는_사이_다른_사람이_고쳤으면_덮지_않고_알린다() {
        when(repo.lockExpense(TEAM, 3)).thenReturn(Optional.of(
                new TripDtos.Expense(3, DAY1, "FOOD", "점심", 20_000, null, null, null)));
        var before = new TripDtos.ExpenseBefore(DAY1, "FOOD", "점심", 10_000L, null, "");
        var req = new TripDtos.ExpenseRequest(DAY1, "FOOD", "점심 식사", 10_000L, null, null, before);

        assertThatThrownBy(() -> service.updateExpense(TEAM, ME, 3, req))
                .isInstanceOf(ApiException.class).hasMessage(TripService.EDITED_BY_OTHER);
        verify(repo, never()).updateExpense(anyLong(), anyLong(), any());
    }

    @Test
    void 날씨_지역만_바꾸면_날짜와_예산은_건드리지_않는다() {
        service.updateRegion(TEAM, ME, new TripDtos.RegionRequest("BUSAN", "부산"));

        verify(repo).updateRegion(TEAM, "BUSAN", "부산");
        verify(repo, never()).updateInfo(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void 대표_사진을_올리는_사이_권한이_빠지면_바꾸지_않는다() {
        when(storage.save(any())).thenReturn(new StorageService.StoredObject("new-cover", 12));
        when(team.canManage(TEAM, ME)).thenReturn(true, false);
        var file = new org.springframework.mock.web.MockMultipartFile("file", "a.png", "image/png",
                new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0});

        assertThatThrownBy(() -> service.uploadCover(TEAM, ME, file)).isInstanceOf(ApiException.class);
        verify(repo, never()).updateCover(anyLong(), any(), any(), any());
    }
}
