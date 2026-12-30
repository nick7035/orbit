package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import com.orbit.ai.AiClient;
import com.orbit.ai.AiRateLimiter;
import com.orbit.community.CommunityAiCheckService.Raw;
import com.orbit.community.CommunityAiCheckService.Reply;
import com.orbit.community.CommunityAiCheckService.Request;
import com.orbit.community.CommunityDtos.RecipeForm;

import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class CommunityAiCheckServiceTest {
    private final AiClient client = mock(AiClient.class);
    private final AiRateLimiter rate = new AiRateLimiter();
    private final CommunityAiCheckService service = new CommunityAiCheckService(true, new CommunityLimits(), rate, client);
    private final JsonMapper json = JsonMapper.builder().build();
    private final Reply ok = new Reply(List.of(), "fake");

    private RecipeForm form(String text) {
        return json.convertValue(Map.of("setups", List.of(Map.of("content", text))), RecipeForm.class);
    }

    private org.mockito.stubbing.OngoingStubbing<Reply> reply() {
        return when(client.postShort(eq("/community/check"), any(), eq(Reply.class)));
    }

    @Test
    void 막힌_글과_빈_글과_끄기는_보내지_않아요() {
        assertThatThrownBy(() -> service.check(1, form("ghp_" + "a1B2c3D4e5".repeat(4))))
                .isInstanceOf(CommunityException.class);
        assertThat(service.check(1, form("010-0000-2746\n ")).status()).isEqualTo("DONE");
        assertThat(new CommunityAiCheckService(false, new CommunityLimits(), rate, client)
                .check(1, form("글")).status()).isEqualTo("SKIPPED");
        verifyNoInteractions(client);
    }

    @Test
    void 전부_가리고_보낸_글로_줄을_찾아요() {
        String field = "setups[0].content";
        Raw hit = new Raw(field, "PERSONAL", "확인", "한\n줄\u202e" + "가".repeat(300));
        reply().thenAnswer(call -> {
            Request request = call.getArgument(1);
            assertThat(request.items().getFirst().text()).isEqualTo("(가림)\n".repeat(300) + "끝\n확인");
            return new Reply(List.of(new Raw("없는칸", "SECRET", "확인", "글"),
                    new Raw(field, "PERSONAL", "없음", "글"), new Raw(field, "PERSONAL", "(가림)", "글"),
                    hit, hit), "fake");
        });
        var result = service.check(1, form("password=abcd1234efgh\r\n".repeat(150)
                + "010-0000-2746\r".repeat(150) + "끝\r확\u200b인"));
        assertThat(result.findings()).singleElement().satisfies(f -> {
            assertThat(f.line()).isEqualTo(302);
            assertThat(f.message()).hasSize(200).doesNotContain("\n", "\u202e");
        });
    }

    @Test
    void 숨은_글자가_경계였던_연락처도_가려요() {
        reply().thenAnswer(call -> {
            Request request = call.getArgument(1);
            assertThat(request.items().getFirst().text()).isEqualTo("tel(가림) 이고 (가림)");
            return ok;
        });
        assertThat(service.check(1, form("tel\u200b010-0000-2746 이고 mail\u200blab@orbit.invalid")).status())
                .isEqualTo("DONE");
    }

    @Test
    void 설정을_먼저_보내고_줄에서_잘라요() {
        RecipeForm form = json.convertValue(Map.of("title", "제목", "tools", List.of("도구"),
                "repoUrl", "https://orbit.invalid", "setups", List.of(Map.of("content", "가".repeat(30000))),
                "prompts", List.of(Map.of("body", "나".repeat(10000)), Map.of("body", "다".repeat(10000)),
                        Map.of("body", "라".repeat(9998) + "\n끝"))), RecipeForm.class);
        reply().thenAnswer(call -> {
            Request request = call.getArgument(1);
            assertThat(request.items()).extracting(CommunityAiCheckService.Item::field)
                    .containsExactly("title", "setups[0].content", "prompts[0].body", "prompts[1].body", "prompts[2].body");
            assertThat(request.items().stream().mapToInt(i -> i.text().length()).sum()).isEqualTo(60000);
            return ok;
        });
        assertThat(service.check(1, form).partial()).isTrue();
    }

    @Test
    void 칸이나_안내가_빈_항목만_빼요() {
        String field = "setups[0].content";
        reply().thenReturn(new Reply(List.of(
                new Raw(null, "PERSONAL", "글", "안내"),
                new Raw(" ", "PERSONAL", "글", "안내"),
                new Raw(field, "PERSONAL", "글", null),
                new Raw(field, "PERSONAL", "글", "\n\u202e "),
                new Raw(field, "PERSONAL", "글", "확인해요")), "fake"));
        var result = service.check(1, form("글"));
        assertThat(result.status()).isEqualTo("DONE");
        assertThat(result.findings()).singleElement().satisfies(f -> assertThat(f.message()).isEqualTo("확인해요"));
    }

    @Test
    void 실패한_글을_로그에_남기지_않아요(CapturedOutput output) {
        reply().thenThrow(new ResourceAccessException("비공개글", new java.net.SocketTimeoutException()))
                .thenReturn(new Reply(null, "fake")).thenReturn(null).thenReturn(ok);
        assertThat(service.check(1, form("비공개글")).status()).isEqualTo("SKIPPED");
        assertThat(output.getAll()).contains("community-check: timeout");
        assertThat(service.check(1, form("글")).status()).isEqualTo("SKIPPED");
        assertThat(service.check(1, form("글")).status()).isEqualTo("SKIPPED");
        assertThat(service.check(1, form("글")).status()).isEqualTo("DONE");
        for (int i = 0; i < 20; i++) {
            rate.check("community-check", 2, 20);
        }
        assertThat(service.check(2, form("글")).status()).isEqualTo("SKIPPED");
        assertThat(output.getAll()).contains("community-check: bad_reply", "community-check: rate_limited")
                .doesNotContain("비공개글");
    }

    @Test
    void 운영자_의견도_실패한_이유만_남겨요(CapturedOutput output) {
        var setup = new CommunityDtos.SetupForm("MCP", "비공개글", null, "내용", null, null);
        when(client.postShort(eq("/community/setup-opinion"), any(), eq(CommunityAiCheckService.Advice.class)))
                .thenThrow(new HttpServerErrorException(HttpStatus.BAD_GATEWAY, "비공개글"))
                .thenThrow(new ResourceAccessException("비공개글")).thenReturn(null);
        for (String reason : List.of("http_502", "unavailable", "bad_reply")) {
            assertThatThrownBy(() -> service.opinion(1, setup)).hasMessageContaining("AI 의견을 불러오지 못했어요");
            assertThat(output.getAll()).contains("community-opinion: " + reason);
        }
        for (int i = 0; i < 60; i++) {
            rate.check("community-opinion", 2, 60);
        }
        assertThatThrownBy(() -> service.opinion(2, setup)).hasMessageContaining("60번");
        assertThat(output.getAll()).contains("community-opinion: rate_limited").doesNotContain("비공개글");
    }

    @Test
    void 같은_회원의_동시_요청만_건너뛰어요() throws Exception {
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        reply().thenAnswer(call -> {
            started.countDown();
            finish.await(5, TimeUnit.SECONDS);
            return ok;
        });
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> service.check(1, form("하나")));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(service.check(1, form("둘")).status()).isEqualTo("SKIPPED");
            finish.countDown();
            assertThat(first.get().status()).isEqualTo("DONE");
        }
    }
}
