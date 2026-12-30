package com.orbit.trip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.error.BusinessException;

/** 여행 사진첩 규칙 (DB 없이 Mockito) */
class TripPhotoServiceTest {

    private static final long TEAM = 7L;
    private static final long ME = 1L;
    private static final long OTHER = 2L;
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0, 1, 2, 3};

    private TripPhotoRepository photos;
    private TripRepository trips;
    private TeamLookup team;
    private StorageService storage;
    private TripPhotoService service;

    @BeforeEach
    void setUp() {
        photos = mock(TripPhotoRepository.class);
        trips = mock(TripRepository.class);
        team = mock(TeamLookup.class);
        storage = mock(StorageService.class);
        // 2026-12-02 10:00 (한국)
        Clock clock = Clock.fixed(Instant.parse("2026-12-02T01:00:00Z"), ZoneId.of("Asia/Seoul"));
        service = new TripPhotoService(photos, trips, mock(TripService.class), team, storage, clock,
                new org.springframework.transaction.support.TransactionTemplate(mock(org.springframework.transaction.PlatformTransactionManager.class)));
        when(photos.ready()).thenReturn(true);
        when(team.canManage(TEAM, ME)).thenReturn(false);
        when(team.members(TEAM)).thenReturn(List.of(new TeamLookup.UserBrief(ME, "나", null)));
        when(team.users(org.mockito.ArgumentMatchers.eq(TEAM), any())).thenReturn(Map.of(ME, new TeamLookup.UserBrief(ME, "나", null)));
        when(storage.save(any())).thenReturn(new StorageService.StoredObject("2026/12/a", 10));
        when(photos.insert(anyLong(), anyString(), anyString(), anyString(), anyLong(), any(), any(), any()))
                .thenReturn(100L);
        when(photos.find(TEAM, 100L)).thenReturn(Optional.of(photo(100L, ME)));
    }

    private static TripPhotoRepository.Photo photo(long id, Long uploader) {
        return new TripPhotoRepository.Photo(id, TEAM, "a".repeat(32), "key-" + id, "image/png", 10,
                LocalDate.of(2026, 12, 20), null, null, uploader, Instant.parse("2026-12-02T01:00:00Z"));
    }

    private static MultipartFile file(String name, byte[] bytes) {
        return new MockMultipartFile("files", name, "image/png", bytes);
    }

    @Test
    void 사진이_아닌_파일은_하나라도_있으면_아무것도_저장하지_않는다() {
        List<MultipartFile> files = List.of(file("ok.png", PNG), file("memo.txt", "hello world!!".getBytes()));

        assertThatThrownBy(() -> service.upload(TEAM, ME, files))
                .isInstanceOf(BusinessException.class).hasMessageContaining("memo.txt");
        verify(storage, never()).save(any());
    }

    @Test
    void 한_번에_20장을_넘게_올릴_수_없다() {
        List<MultipartFile> files = new ArrayList<>(Collections.nCopies(TripPhotoService.MAX_PER_UPLOAD + 1,
                file("a.png", PNG)));

        assertThatThrownBy(() -> service.upload(TEAM, ME, files)).isInstanceOf(BusinessException.class);
        verify(storage, never()).save(any());
    }

    @Test
    void 사진_정보가_없으면_올린_날_한국_시간으로_넣는다() {
        service.upload(TEAM, ME, List.of(file("a.png", PNG)));

        verify(photos).insert(eq(TEAM), anyString(), eq("2026/12/a"), eq("image/png"), eq(10L),
                eq(LocalDate.of(2026, 12, 2)), eq(null), eq(ME));
    }

    @Test
    void JPG_사진_정보의_찍은_날로_넣는다() {
        service.upload(TEAM, ME, List.of(file("a.jpg", ExifDateTest.jpegWithDate("2026:12:20 14:30:05"))));

        verify(photos).insert(eq(TEAM), anyString(), anyString(), eq("image/jpeg"), anyLong(),
                eq(LocalDate.of(2026, 12, 20)), eq(LocalDateTime.of(2026, 12, 20, 14, 30, 5)), eq(ME));
    }

    @Test
    void 남이_올린_사진은_팀장_관리자만_지운다() {
        when(photos.find(TEAM, 5L)).thenReturn(Optional.of(photo(5L, OTHER)));

        assertThatThrownBy(() -> service.delete(TEAM, ME, 5L)).isInstanceOf(ApiException.class);
        verify(photos, never()).delete(anyLong(), anyLong());

        when(team.canManage(TEAM, ME)).thenReturn(true);
        service.delete(TEAM, ME, 5L);
        verify(photos).delete(TEAM, 5L);
        verify(storage).deleteQuietly("key-5");
    }

    @Test
    void 내가_올린_사진은_지울_수_있다() {
        when(photos.find(TEAM, 5L)).thenReturn(Optional.of(photo(5L, ME)));

        service.delete(TEAM, ME, 5L);

        verify(photos).delete(TEAM, 5L);
    }

    @Test
    void 설명은_200자까지() {
        when(photos.find(TEAM, 5L)).thenReturn(Optional.of(photo(5L, ME)));
        var req = new TripPhotoService.PhotoPatch("가".repeat(201), null);

        assertThatThrownBy(() -> service.patch(TEAM, ME, 5L, req)).isInstanceOf(BusinessException.class);
        verify(photos, never()).updateCaption(anyLong(), anyLong(), any());
    }

    @Test
    void 대표_사진으로는_팀장_관리자만_내용을_복사해서_쓴다() {
        when(photos.find(TEAM, 5L)).thenReturn(Optional.of(photo(5L, ME)));
        assertThatThrownBy(() -> service.useAsCover(TEAM, ME, 5L)).isInstanceOf(ApiException.class);

        when(team.canManage(TEAM, ME)).thenReturn(true);
        when(storage.load("key-5")).thenReturn(new ByteArrayResource(PNG));
        when(storage.save(any())).thenReturn(new StorageService.StoredObject("copy", 15));
        when(trips.lockCover(TEAM)).thenReturn("old-cover");

        var res = service.useAsCover(TEAM, ME, 5L);

        assertThat(res.coverUrl()).startsWith(TripService.COVER_PREFIX);
        verify(trips).updateCover(eq(TEAM), anyString(), eq("copy"), eq("image/png"));
        // 예전 대표 사진만 지우고, 사진첩 사진(key-5)은 그대로예요
        verify(storage).deleteQuietly("old-cover");
        verify(storage, never()).deleteQuietly("key-5");
    }

    @Test
    void V60_전이면_사진첩은_빈_목록과_안내() {
        when(photos.ready()).thenReturn(false);
        when(trips.info(TEAM)).thenReturn(new TripRepository.InfoRow(TEAM, null, null, null, null, 0, null, null, true));

        assertThat(service.album(TEAM, ME).ready()).isFalse();
        assertThatThrownBy(() -> service.upload(TEAM, ME, List.of(file("a.png", PNG))))
                .isInstanceOf(ApiException.class).hasMessage(TripPhotoService.NOT_READY);
    }

    @Test
    void 사진_주소는_32글자_무작위만_받는다() {
        assertThatThrownBy(() -> service.byToken("../etc/passwd")).isInstanceOf(ApiException.class);
        verify(photos, never()).byToken(anyString());
    }

}
