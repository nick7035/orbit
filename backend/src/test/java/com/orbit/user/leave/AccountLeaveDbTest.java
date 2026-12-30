package com.orbit.user.leave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.orbit.auth.AuthService;
import com.orbit.auth.dto.LoginRequest;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.user.leave.AccountLeaveDtos.BlockKind;
import com.orbit.user.leave.AccountLeaveDtos.Blocker;
import com.orbit.user.leave.AccountLeaveDtos.Reason;
import com.orbit.user.leave.AccountLeaveDtos.Request;

/** 회원 탈퇴. ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false", "orbit.ai.stt.worker=false"
})
class AccountLeaveDbTest {

    private static final String PASSWORD = "leave-test-1";

    @Autowired JdbcTemplate jdbc;
    @Autowired AccountLeaveService service;
    @Autowired PasswordEncoder encoder;
    @Autowired UserTokens tokens;
    @Autowired AuthService auth;
    @Autowired com.orbit.user.UserService users;

    private long me;
    private String email;
    private long other;
    private final List<Long> contracts = new ArrayList<>();

    @BeforeEach
    void setUp() {
        email = UUID.randomUUID() + "@x.com";
        me = jdbc.queryForObject("insert into users (email, name, nickname, password_hash) values (?, '홍길동', '길동이', ?) returning id",
                Long.class, email, encoder.encode(PASSWORD));
        other = user("상대");
    }

    /** 외주는 회원을 지우지 못하게 막아서, 남겨 두면 회원을 모두 지우고 시작하는 다른 테스트가 실패해요 */
    @AfterEach
    void removeContracts() {
        contracts.forEach(id -> jdbc.update("delete from contracts where id = ?", id));
    }

    private long user(String name) {
        return jdbc.queryForObject("insert into users (email, name) values (?, ?) returning id", Long.class,
                UUID.randomUUID() + "@x.com", name);
    }

    private long team(String name, long leader, Long... others) {
        long id = jdbc.queryForObject("insert into teams (name, template, created_by) values (?, 'DEV', ?) returning id",
                Long.class, name, leader);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", id, leader);
        for (Long o : others) {
            jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'MEMBER')", id, o);
        }
        return id;
    }

    private long profile(long owner) {
        return jdbc.queryForObject("""
                insert into market_profiles (owner_type, user_id, headline, bio, is_public)
                values ('USER', ?, '소개', '자세한 소개', true) returning id""", Long.class, owner);
    }

    private long contract(long client, long profile, String status) {
        long id = jdbc.queryForObject("""
                insert into contracts (client_id, profile_id, source, total_amount, status, title, pay_mode)
                values (?, ?, 'QUOTE', 100000, ?, '로고 만들기', 'ESCROW') returning id""", Long.class, client, profile, status);
        contracts.add(id);
        return id;
    }

    /** 승인돼서 user 몫으로 쌓인 수익금 */
    private void earn(long user, int amount) {
        long p = profile(user);
        long c = contract(other, p, "COMPLETED");
        long m = jdbc.queryForObject("insert into milestones (contract_id, title, ratio_pct, status) values (?, '끝', 100, 'APPROVED') returning id",
                Long.class, c);
        long s = jdbc.queryForObject("""
                insert into settlements (milestone_id, contract_id, profile_id, amount, gross, status)
                values (?, ?, ?, ?, ?, 'PAID') returning id""", Long.class, m, c, p, amount, amount);
        jdbc.update("insert into revenue_shares (settlement_id, user_id, amount) values (?, ?, ?)", s, user, amount);
    }

    private static Request request() {
        return new Request(Reason.RARELY_USED, null, PASSWORD, null, null);
    }

    private List<BlockKind> kinds(long user) {
        return service.check(user).blockers().stream().map(Blocker::kind).toList();
    }

    private void assertFails(Request request, ErrorCode code) {
        assertThatThrownBy(() -> service.leave(me, request))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(code);
        assertThat(jdbc.queryForObject("select email from users where id = ?", String.class, me)).isEqualTo(email);
        assertThat(count("account_withdrawals where user_id = " + me)).isZero();
    }

    private int count(String from) {
        return jdbc.queryForObject("select count(*) from " + from, Integer.class);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void 캐릭터_칸이_없어도_탈퇴해요() {
        jdbc.update("alter table community.community_profiles rename column avatar to old_avatar");
        jdbc.update("insert into community.community_profiles (user_id, nickname) values (?, ?)", me, "별명" + me);
        service.leave(me, new Request(Reason.OTHER, "다른 이유", PASSWORD, null, null));
        assertThat(jdbc.queryForObject("select nickname from community.community_profiles where user_id = ?",
                String.class, me)).isEqualTo("탈퇴회원" + me);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void 팔로우_표가_없어도_탈퇴해요() {
        jdbc.update("alter table community.member_follows rename to member_follows_off");
        service.leave(me, request());
        assertThat(count("account_withdrawals where user_id = " + me)).isOne();
    }

    @Test
    void 탈퇴하면_개인_정보가_지워지고_로그인이_끊겨요() {
        String token = tokens.issue(me).value();
        assertThat(tokens.verify(token)).isPresent();
        jdbc.update("insert into user_oauth_accounts (user_id, provider, provider_user_id) values (?, 'KAKAO', ?)", me, "k" + me);
        jdbc.update("insert into withdrawal_accounts (user_id, bank, account_no, holder) values (?, '은행', '12345678', '홍길동')", me);
        jdbc.update("insert into notifications (user_id, type, title) values (?, 'TEAM', '알림')", me);
        // 다른 사람이 팀장인 여행 팀에서 여행 도우미와 나눈 대화. 팀은 남아도 내 대화는 지워져야 해요
        jdbc.update("insert into trip_chat_messages (team_id, user_id, role, content) values (?, ?, 'user', '비밀 질문')",
                team("여행", other, me), me);
        jdbc.update("insert into community.community_profiles (user_id, nickname, avatar) values (?, ?, 'alien-mint')", me, "별명" + me);
        long shared = team("같이 쓰는 팀", other, me);
        jdbc.update("insert into team_member_profiles (team_id, user_id, display_name) values (?, ?, '길동 대리')", shared, me);
        long p = profile(me);
        contract(other, p, "COMPLETED");

        service.leave(me, new Request(Reason.OTHER, " 다른 이유 ", PASSWORD, null, null));

        assertThat(jdbc.queryForMap("select email, name, nickname, password_hash, avatar_url from users where id = ?", me))
                .containsEntry("email", "left_" + me + "@left.orbit.local").containsEntry("name", "탈퇴한 회원")
                .containsEntry("nickname", null).containsEntry("password_hash", null).containsEntry("avatar_url", null);
        assertThat(jdbc.queryForObject("select detail from account_withdrawals where user_id = ? and reason = 'OTHER'",
                String.class, me)).isEqualTo("다른 이유");
        for (String table : List.of("user_oauth_accounts", "withdrawal_accounts", "notifications", "trip_chat_messages", "team_member_profiles",
                "team_members")) {
            assertThat(count(table + " where user_id = " + me)).as(table).isZero();
        }
        assertThat(jdbc.queryForObject("select nickname from community.community_profiles where user_id = ?", String.class, me))
                .isEqualTo("탈퇴회원" + me);
        assertThat(count("community.community_profiles where user_id = " + me + " and avatar is null")).isOne();
        assertThat(count("market_profiles where id = " + p + " and not is_public and not available and bio is null")).isOne();
        assertThat(count("contracts where profile_id = " + p)).isOne(); // 거래 기록은 남아요
        assertThat(count("teams where id = " + shared)).isOne();
        assertThat(tokens.verify(token)).isEmpty();
        assertThatThrownBy(() -> auth.login(new LoginRequest(email, PASSWORD, false)))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.LOGIN_FAILED);
        // 같은 이메일로 다시 가입할 수 있어요
        jdbc.update("insert into users (email, name) values (?, '새 회원')", email);
    }

    @Test
    void 입금_대기_외주가_있으면_의뢰인도_작업자도_탈퇴할_수_없어요() {
        long c = contract(me, profile(other), "PENDING_PAYMENT");
        assertThat(kinds(me)).containsExactly(BlockKind.PAYMENT_WAITING);
        assertThat(kinds(other)).containsExactly(BlockKind.PAYMENT_WAITING);
        assertFails(request(), ErrorCode.ACCOUNT_LEAVE_BLOCKED);

        jdbc.update("update contracts set status = 'CANCELLED' where id = ?", c);
        service.leave(me, request());
        assertThat(count("account_withdrawals where user_id = " + me)).isOne();
    }

    @Test
    void 진행_중인_외주를_맡고_있으면_막아요() {
        contract(other, profile(user("작업자")), "IN_PROGRESS");
        assertThat(kinds(me)).isEmpty(); // 남의 외주는 상관없어요
        contract(other, profile(me), "IN_PROGRESS");
        assertThat(kinds(me)).containsExactly(BlockKind.CONTRACT_LIVE);
        assertFails(request(), ErrorCode.ACCOUNT_LEAVE_BLOCKED);
    }

    @Test
    void 출금할_수_있는_수익금이_있으면_막아요() {
        earn(me, 50_000);
        assertThat(kinds(me)).containsExactly(BlockKind.EARNINGS);
        assertFails(request(), ErrorCode.ACCOUNT_LEAVE_BLOCKED);
    }

    @Test
    void 최소_출금액보다_적은_수익금도_막고_탈퇴_창에서_전액_출금하면_탈퇴할_수_있어요() {
        earn(me, 3_000);
        // 계좌가 없으면 출금할 수 없어요
        assertThat(service.check(me).blockers()).singleElement().matches(b -> !b.withdrawAll());
        assertWithdrawRefused();
        assertFails(request(), ErrorCode.ACCOUNT_LEAVE_BLOCKED);

        jdbc.update("insert into withdrawal_accounts (user_id, bank, account_no, holder) values (?, '은행', '12345678', '홍길동')", me);
        assertThat(service.check(me).blockers()).singleElement()
                .matches(Blocker::withdrawAll).matches(b -> b.message().contains("3,000원") && b.message().contains("****5678"));

        assertThat(service.withdrawAll(me).blockers()).isEmpty();
        assertThat(count("withdrawals where user_id = " + me + " and amount = 3000 and status = 'PAID'")).isOne();
        assertWithdrawRefused(); // 두 번 출금되지 않아요
        service.leave(me, request());
        assertThat(count("account_withdrawals where user_id = " + me)).isOne();
        assertThat(count("withdrawals where user_id = " + me)).isOne(); // 출금 기록은 남아요
    }

    @Test
    void 다른_막는_것이_있으면_탈퇴_창에서_출금할_수_없어요() {
        earn(me, 3_000);
        jdbc.update("insert into withdrawal_accounts (user_id, bank, account_no, holder) values (?, '은행', '12345678', '홍길동')", me);
        team("우리 팀", me, other);
        assertThat(kinds(me)).containsExactly(BlockKind.TEAM_LEADER, BlockKind.EARNINGS);
        assertWithdrawRefused();
        assertThat(count("withdrawals where user_id = " + me)).isZero();
    }

    private void assertWithdrawRefused() {
        assertThatThrownBy(() -> service.withdrawAll(me))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.WITHDRAW_INVALID);
    }

    @Test
    void 다른_팀원이_있는_팀의_팀장은_막아요() {
        long t = team("우리 팀", me, other);
        assertThat(kinds(me)).containsExactly(BlockKind.TEAM_LEADER);
        assertFails(request(), ErrorCode.ACCOUNT_LEAVE_BLOCKED);
        assertThat(count("team_members where team_id = " + t)).isEqualTo(2);
    }

    @Test
    void 혼자_쓰던_팀은_지우고_외주_기록이_있는_팀은_보관해요() {
        long alone = team("혼자 팀", me);
        long personal = team("개인 공간", me);
        jdbc.update("update teams set personal = true where id = ?", personal);
        long worked = team("외주 팀", me);
        long c = contract(other, profile(me), "COMPLETED");
        jdbc.update("update contracts set workspace_team_id = ? where id = ?", worked, c);
        assertThat(service.check(me).deletedTeams()).containsExactly("혼자 팀", "개인 공간");

        service.leave(me, request());

        assertThat(count("teams where id in (" + alone + "," + personal + ")")).isZero();
        assertThat(count("teams where id = " + worked + " and archived_at is not null")).isOne();
        assertThat(count("team_members where user_id = " + me)).isZero();
    }

    @Test
    void 탈퇴하면_내_의뢰와_지원과_견적으로_새_외주가_생기지_않아요() {
        long p = profile(me);
        long mine = jdbc.queryForObject("""
                insert into client_requests (client_id, title, description, budget_type) values (?, '의뢰', '내용', 'QUOTE') returning id""",
                Long.class, me);
        long theirs = jdbc.queryForObject("""
                insert into client_requests (client_id, title, description, budget_type) values (?, '의뢰', '내용', 'QUOTE') returning id""",
                Long.class, other);
        jdbc.update("insert into request_applications (request_id, profile_id, price, days) values (?, ?, 10000, 3)", theirs, p);
        jdbc.update("insert into quotes (profile_id, client_id, title, price, days) values (?, ?, '견적', 10000, 3)", p, other);

        service.leave(me, request());

        assertThat(count("client_requests where id = " + mine + " and status = 'CLOSED'")).isOne();
        assertThat(count("client_requests where id = " + theirs + " and status = 'OPEN'")).isOne();
        assertThat(count("request_applications where profile_id = " + p + " and status = 'WITHDRAWN'")).isOne();
        assertThat(count("quotes where profile_id = " + p + " and status = 'EXPIRED'")).isOne();
    }

    @Test
    void 본인_확인과_사유를_봐요() {
        assertFails(new Request(Reason.RARELY_USED, null, "wrong-pass", null, null), ErrorCode.WRONG_PASSWORD);
        assertFails(new Request(Reason.RARELY_USED, null, null, AccountLeaveService.CONFIRM, null), ErrorCode.WRONG_PASSWORD);
        assertFails(new Request(Reason.OTHER, "  ", PASSWORD, null, null), ErrorCode.INVALID_INPUT);
        assertFails(new Request(Reason.OTHER, "가\0나", PASSWORD, null, null), ErrorCode.INVALID_INPUT);
        assertFails(new Request(Reason.OTHER, "가\ud800나", PASSWORD, null, null), ErrorCode.INVALID_INPUT);

        // 비밀번호가 없는 소셜 회원은 문구로 확인해요
        assertThat(service.check(other).needsPassword()).isFalse();
        assertThatThrownBy(() -> service.leave(other, new Request(Reason.REJOIN, null, null, "탈퇴", null)))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        service.leave(other, new Request(Reason.REJOIN, null, null, "탈퇴합니다", null));
        assertThat(count("account_withdrawals where user_id = " + other)).isOne();
    }

    @Test
    void 확인하지_않은_팀이_생기면_지우지_않고_다시_물어봐요() {
        long seen = team("본 팀", me);
        List<Long> ids = service.check(me).deletedTeamIds();
        assertThat(ids).containsExactly(seen);

        long added = team("늦게 만든 팀", me);
        assertFails(new Request(Reason.RARELY_USED, null, PASSWORD, null, ids), ErrorCode.ACCOUNT_LEAVE_BLOCKED);
        assertThat(count("teams where id in (" + seen + ", " + added + ")")).isEqualTo(2);

        // 줄어든 것은 괜찮아요
        jdbc.update("delete from teams where id = ?", added);
        service.leave(me, new Request(Reason.RARELY_USED, null, PASSWORD, null, List.of(seen, added)));
        assertThat(count("teams where id = " + seen)).isZero();
    }

    @Test
    void 탈퇴한_뒤에_늦게_온_내_정보_수정은_이름을_되살리지_못해요() {
        service.leave(me, request());
        assertThatThrownBy(() -> users.updateProfile(me, new com.orbit.user.dto.UpdateProfileRequest("홍길동", "길동이")))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED);
        assertThat(jdbc.queryForObject("select name from users where id = ?", String.class, me)).isNotEqualTo("홍길동");
    }
}
