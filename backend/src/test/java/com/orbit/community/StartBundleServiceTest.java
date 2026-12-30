package com.orbit.community;

import static com.orbit.community.FollowTestData.prompt;
import static com.orbit.community.FollowTestData.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** 시작 묶음의 한도: 주소별 횟수와 "한 번에 하나" 자리. DB 없이 돌아요 */
class StartBundleServiceTest {

    private final RecipeRepository recipes = mock(RecipeRepository.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final StartBundleService service = service(20);
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    private StartBundleService service(int perMinute) {
        return new StartBundleService(recipes, mock(OgPage.class), manager, perMinute);
    }

    private void found() {
        when(recipes.find(anyLong(), any())).thenReturn(Optional.of(row("제목", "1. 만들기")));
        when(recipes.prompts(anyLong())).thenReturn(List.of(prompt("a")));
    }

    private static void assertLimited(Throwable e) {
        assertThat(((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.COMMUNITY_RATE_LIMITED);
    }

    @Test
    void 자리가_차_있으면_기다렸다가_돼요() throws Exception {
        found();
        service.slot.acquire();
        CompletableFuture.delayedExecutor(500, TimeUnit.MILLISECONDS).execute(service.slot::release);
        assertThat(service.bundle(7, new MockHttpServletRequest(), response).recipeId()).isEqualTo(7);
        assertThat(service.slot.availablePermits()).isEqualTo(1);
    }

    @Test
    void 삼_초가_지나도_자리가_없으면_429_이고_읽지도_반납하지도_않아요() throws Exception {
        service.slot.acquire();
        long started = System.nanoTime();
        assertThatThrownBy(() -> service.bundle(7, new MockHttpServletRequest(), response))
                .satisfies(StartBundleServiceTest::assertLimited);
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isGreaterThanOrEqualTo(2900);
        assertThat(response.getHeader("Retry-After")).isEqualTo("5");
        assertThat(service.slot.availablePermits()).isZero();
        verify(recipes, never()).find(anyLong(), any());
    }

    @Test
    void 없는_설계도와_예외에도_자리를_돌려줘요() {
        when(recipes.find(anyLong(), any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.bundle(7, new MockHttpServletRequest(), response))
                .satisfies(e -> assertThat(((BusinessException) e).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        assertThat(service.slot.availablePermits()).isEqualTo(1);
        when(recipes.find(anyLong(), any())).thenThrow(new IllegalStateException("DB"));
        assertThatThrownBy(() -> service.bundle(7, new MockHttpServletRequest(), response))
                .isInstanceOf(IllegalStateException.class);
        assertThat(service.slot.availablePermits()).isEqualTo(1);
    }

    @Test
    void 읽기_전용이고_같은_시점을_보는_트랜잭션으로_읽어요() {
        found();
        service.bundle(7, new MockHttpServletRequest(), response);
        ArgumentCaptor<TransactionDefinition> used = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(manager).getTransaction(used.capture());
        assertThat(used.getValue().isReadOnly()).isTrue();
        assertThat(used.getValue().getIsolationLevel()).isEqualTo(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Test
    void 횟수_0_이면_세지_않아요() {
        found();
        StartBundleService off = service(0);
        for (int i = 0; i < 25; i++) {
            off.bundle(7, new MockHttpServletRequest(), new MockHttpServletResponse());
        }
        assertThat(off.slot.availablePermits()).isEqualTo(1);
    }
}
