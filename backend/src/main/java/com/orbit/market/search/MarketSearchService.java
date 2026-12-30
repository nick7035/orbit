package com.orbit.market.search;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.IntStream;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.orbit.common.ClientAddress;
import com.orbit.common.SlidingWindow;
import com.orbit.common.TableCheck;

/**
 * 많이 찾는 검색어: 최근 7일 동안 많이 찾은 말 5개.
 *   - 누가 찾았는지는 저장하지 않고 날짜·말별 횟수만 남겨요
 *   - 같은 사람이 같은 말을 여러 번 찾아도 하루에 한 번만 세요 (이 확인은 서버 메모리에서만 해요)
 *   - 한 번만 나온 말은 추천하지 않아요 (이름 같은 개인적인 말이 남에게 보이지 않게)
 */
@Service
public class MarketSearchService {

    static final int TOP = 5;
    static final int MIN_HITS = 2;
    static final int RECENT_DAYS = 7;
    private static final int KEEP_DAYS = 30;
    private static final int MAX_PER_DAY = 100;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final JdbcTemplate jdbc;
    private final TableCheck table;
    private final SlidingWindow seen = new SlidingWindow(Duration.ofDays(1), 50_000);
    private final SlidingWindow people = new SlidingWindow(Duration.ofDays(1), 50_000);

    public MarketSearchService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.table = new TableCheck("market_search_terms", "많이 찾는 검색어",
                () -> TableCheck.exists(jdbc, "market.market_search_terms"), Clock.systemUTC());
    }

    /** 검색 한 번 세기. 추천에 못 쓰는 말이면 조용히 넘어가요 */
    public void record(String raw, Long userId, String address) {
        String term = SearchTerms.clean(raw);
        if (term == null || !table.ready()) {
            return;
        }
        String who = userId != null ? "u:" + userId : "a:" + ClientAddress.key(address);
        if (!people.tryAcquire(who, MAX_PER_DAY) || !seen.tryAcquire(who + "|" + SearchTerms.key(term), 1)) {
            return;
        }
        jdbc.update("""
                insert into market.market_search_terms (searched_on, term) values (?, ?)
                on conflict (searched_on, term) do update set hits = market_search_terms.hits + 1
                """, LocalDate.now(SEOUL), term);
    }

    /** 많이 찾는 말 하나. move 는 어제 순위와 견준 것: UP 올랐어요(새로 들어온 말도) / DOWN 내려갔어요 / SAME 그대로 */
    public record PopularTerm(String term, String move) {
    }

    /** 1등부터 5등까지. 아직 모인 것이 적으면 5개보다 적어요 */
    public List<PopularTerm> popular() {
        if (!table.ready()) {
            return List.of();
        }
        LocalDate today = LocalDate.now(SEOUL);
        List<String> now = ranked(today, TOP);
        // 5등 밖에 있던 말도 "올랐다" 를 알 수 있게 어제는 넉넉히 봐요
        List<String> before = ranked(today.minusDays(1), 1000).stream().map(SearchTerms::key).toList();
        return IntStream.range(0, now.size())
                .mapToObj(i -> new PopularTerm(now.get(i), move(before, SearchTerms.key(now.get(i)), i)))
                .toList();
    }

    /** 어제 기록이 하나도 없으면 견줄 것이 없어서 모두 SAME */
    static String move(List<String> before, String key, int rank) {
        int was = before.indexOf(key);
        if (before.isEmpty() || was == rank) {
            return "SAME";
        }
        return was < 0 || was > rank ? "UP" : "DOWN";
    }

    /** until 까지 7일 동안의 순위. 띄어쓰기만 다른 말은 합쳐 세고, 그중 가장 많이 쓴 모양 하나만 남겨요 */
    private List<String> ranked(LocalDate until, int limit) {
        return jdbc.queryForList("""
                select (array_agg(term order by hits desc, term))[1]
                  from (select term, sum(hits) as hits, max(searched_on) as last_on
                          from market.market_search_terms where searched_on > ? and searched_on <= ? group by term) t
                 group by replace(term, ' ', '') having sum(hits) >= ?
                 order by sum(hits) desc, max(last_on) desc, replace(term, ' ', '') limit ?
                """, String.class, until.minusDays(RECENT_DAYS), until, MIN_HITS, limit);
    }

    /** 매일 새벽, 더 안 쓰는 기록 지우기 */
    @Scheduled(cron = "0 25 4 * * *", zone = "Asia/Seoul")
    public void deleteOld() {
        if (table.ready()) {
            jdbc.update("delete from market.market_search_terms where searched_on < ?", LocalDate.now(SEOUL).minusDays(KEEP_DAYS));
        }
    }
}
