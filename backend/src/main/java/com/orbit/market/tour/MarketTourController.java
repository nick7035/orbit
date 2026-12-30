package com.orbit.market.tour;

import java.time.Clock;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.TableCheck;
import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** 처음 이용자 튜토리얼을 이 계정에 또 물어볼지. 한 번 답하면 다른 컴퓨터에서도 다시 묻지 않아요 */
@Tag(name = "마켓 튜토리얼", description = "처음 이용자 안내를 봤는지")
@RestController
@RequestMapping("/api/market/tour")
public class MarketTourController {

    /** ask: "오르빗 마켓은 처음이신가요?" 를 물어볼지 */
    public record Tour(boolean ask) {
    }

    /** skipped: 이용해 봐서 안 봤으면 true */
    public record Answer(boolean skipped) {
    }

    private final JdbcTemplate jdbc;
    private final TableCheck table;

    public MarketTourController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.table = new TableCheck("market_tour_answers", "마켓 튜토리얼 물어보기",
                () -> TableCheck.exists(jdbc, "market.market_tour_answers"), Clock.systemUTC());
    }

    @Operation(summary = "튜토리얼을 물어볼지", description = "답을 저장할 표가 아직 없으면 매번 묻지 않게 false 예요")
    @GetMapping
    public ApiResponse<Tour> tour(@LoginUser Long userId) {
        boolean ask = table.ready() && Boolean.FALSE.equals(jdbc.queryForObject(
                "select exists (select 1 from market.market_tour_answers where user_id = ?)", Boolean.class, userId));
        return ApiResponse.ok(new Tour(ask));
    }

    @Operation(summary = "튜토리얼을 봤거나 안 보기로 했어요")
    @PostMapping("/answer")
    public ApiResponse<Void> answer(@RequestBody Answer answer, @LoginUser Long userId) {
        if (table.ready()) {
            jdbc.update("insert into market.market_tour_answers (user_id, answer) values (?, ?) on conflict (user_id) do nothing",
                    userId, answer.skipped() ? "SKIPPED" : "SEEN");
        }
        return ApiResponse.ok();
    }
}
