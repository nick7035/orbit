package com.orbit.trip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import com.orbit.ai.AiClient;
import com.orbit.ai.AiRateLimiter;
import com.orbit.common.ApiException;

class TripReceiptServiceTest {

    private final TripService tripService = mock(TripService.class);
    private final AiClient ai = mock(AiClient.class);
    private final TripReceiptService service = new TripReceiptService(tripService, ai, mock(AiRateLimiter.class));

    @Test
    void 영수증을_읽어_지출_초안을_준다() {
        when(ai.postQuick(eq("/travel/receipt"), any(), eq(TripReceiptService.AiReceipt.class)))
                .thenReturn(new TripReceiptService.AiReceipt("2026-12-20", "초당순두부 점심", 24000L, "FOOD", "m"));
        var file = new MockMultipartFile("file", "r.jpg", "image/jpeg", new byte[] {1, 2, 3});

        var draft = service.read(3, 1, file);

        verify(tripService).requireTravel(3, 1);
        assertThat(draft).isEqualTo(new TripReceiptService.Draft(LocalDate.of(2026, 12, 20), "초당순두부 점심", 24000L,
                "FOOD", false));
    }

    @Test
    void 사진이_아니면_AI_를_부르지_않는다() {
        var file = new MockMultipartFile("file", "r.pdf", "application/pdf", new byte[] {1});

        assertThatThrownBy(() -> service.read(3, 1, file)).isInstanceOf(ApiException.class);
        verify(ai, never()).postQuick(any(), any(), any());
    }

    @Test
    void 이상한_값은_비운다() {
        var draft = TripReceiptService.toDraft(new TripReceiptService.AiReceipt("12/20", " ", -1L, "BAR", "fake"));

        assertThat(draft).isEqualTo(new TripReceiptService.Draft(null, null, null, null, true));
    }
}
