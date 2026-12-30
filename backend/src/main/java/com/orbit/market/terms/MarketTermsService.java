package com.orbit.market.terms;

import java.time.Clock;
import java.time.OffsetDateTime;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.orbit.common.TableCheck;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** 마켓 약관 동의 (market_terms_agreements, V101). Orbit 계정이 있어도 마켓은 따로 동의해야 쓸 수 있어요 */
@Service
public class MarketTermsService {

    /** 지금 약관 버전. 약관 글(frontend 의 marketTerms.js)을 바꾸면 둘을 같이 올려요. 올리면 모두 다시 동의해요 */
    public static final String VERSION = "2026-12-24";

    private static final String TABLE = "market.market_terms_agreements";

    /** ready 가 false 면 이 DB 에 표가 아직 없어서 동의를 받지 않아요 */
    public record Status(boolean ready, String version, boolean agreed, OffsetDateTime agreedAt, boolean marketing) {
    }

    public record AgreeRequest(String version, boolean age, boolean service, boolean trade, boolean privacy,
                               boolean marketing) {
    }

    private final JdbcTemplate jdbc;
    private final TableCheck tables;

    public MarketTermsService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.tables = new TableCheck(TABLE, "마켓 약관 동의", () -> TableCheck.exists(jdbc, TABLE),
                Clock.systemDefaultZone());
    }

    public Status status(long userId) {
        if (!tables.ready()) {
            return new Status(false, VERSION, false, null, false);
        }
        return jdbc.query("select agreed_at, marketing from " + TABLE + " where user_id = ? and version = ?",
                        (rs, i) -> new Status(true, VERSION, true, rs.getObject("agreed_at", OffsetDateTime.class),
                                rs.getBoolean("marketing")), userId, VERSION)
                .stream().findFirst().orElse(new Status(true, VERSION, false, null, false));
    }

    /** 필수 4개에 모두 동의해야 저장해요. 두 번 눌러도 처음 동의한 시각은 그대로예요 */
    public Status agree(long userId, AgreeRequest r) {
        requireReady();
        if (!VERSION.equals(r.version())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "약관이 새로 바뀌었어요. 화면을 새로고침한 뒤 다시 확인해 주세요");
        }
        if (!(r.age() && r.service() && r.trade() && r.privacy())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "필수 약관에 모두 동의해 주세요");
        }
        jdbc.update("insert into " + TABLE + " (user_id, version, marketing) values (?, ?, ?) on conflict do nothing",
                userId, VERSION, r.marketing());
        return status(userId);
    }

    /** 선택 동의(혜택·소식 받기) 켜기·끄기 */
    public Status marketing(long userId, boolean on) {
        requireReady();
        int n = jdbc.update("update " + TABLE + " set marketing = ?, marketing_at = now() where user_id = ? and version = ?",
                on, userId, VERSION);
        if (n == 0) {
            throw new BusinessException(ErrorCode.MARKET_TERMS_REQUIRED);
        }
        return status(userId);
    }

    /** 아직 동의하지 않았으면 403. 표가 없는 DB 에서는 막지 않아요 */
    public void requireAgreed(long userId) {
        Status s = status(userId);
        if (s.ready() && !s.agreed()) {
            throw new BusinessException(ErrorCode.MARKET_TERMS_REQUIRED);
        }
    }

    private void requireReady() {
        if (!tables.ready()) {
            throw new BusinessException(ErrorCode.MARKET_TERMS_NOT_READY);
        }
    }
}
