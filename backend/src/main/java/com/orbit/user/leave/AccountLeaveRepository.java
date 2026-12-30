package com.orbit.user.leave;

import java.time.Clock;
import java.util.List;
import java.util.Objects;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;
import com.orbit.user.leave.AccountLeaveDtos.Reason;

/** 회원 탈퇴에 필요한 확인과 개인 정보 지우기 */
@Repository
public class AccountLeaveRepository {

    /** 끝나지 않은 외주. client = 내가 의뢰인 */
    record LiveContract(long id, String title, String status, boolean client) {
    }

    /** 내가 들어간 팀. contracted = 외주 기록이 가리켜서 지우면 안 되는 팀 */
    record MyTeam(long id, String name, boolean leader, int members, boolean contracted) {
        boolean alone() {
            return members == 1;
        }
    }

    private final JdbcTemplate jdbc;
    private final TableCheck table;

    public AccountLeaveRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.table = new TableCheck("account_withdrawals", "회원 탈퇴",
                () -> TableCheck.exists(jdbc, "account_withdrawals"), Clock.systemDefaultZone());
    }

    /** V97 의 표가 있는지 */
    boolean ready() {
        return table.ready();
    }

    /** 확인하는 동안 내 마켓 프로필로 새 외주가 시작되지 않게 잠가요 */
    void lockProfiles(long userId) {
        jdbc.queryForList("select id from market_profiles where user_id = ? order by id for update", Long.class, userId);
    }

    /**
     * 내가 걸려 있는 끝나지 않은 외주: 의뢰인, 개인 프로필로 맡음, 맡은 팀의 팀장.
     * 완료됐어도 잔금이 아직 오가지 않았거나 분쟁이 열려 있으면 포함해요.
     */
    List<LiveContract> liveContracts(long userId) {
        return jdbc.query("""
                select c.id, coalesce(c.title, '외주 #' || c.id) as title, c.status, c.client_id = ? as client
                  from contracts c join market_profiles p on p.id = c.profile_id
                 where (c.client_id = ? or p.user_id = ?
                        or exists (select 1 from team_members m
                                    where m.team_id = p.team_id and m.user_id = ? and m.role = 'LEADER'))
                   and (c.status in ('PENDING_PAYMENT', 'IN_PROGRESS', 'DISPUTED')
                        or (c.status = 'COMPLETED'
                            and (exists (select 1 from settlements t
                                          where t.contract_id = c.id and t.status in ('PENDING', 'SENT', 'HELD'))
                                 or exists (select 1 from disputes d where d.contract_id = c.id and d.status = 'OPEN'))))
                 order by c.id
                """, (rs, i) -> new LiveContract(rs.getLong("id"), rs.getString("title"), rs.getString("status"),
                rs.getBoolean("client")), userId, userId, userId, userId);
    }

    /** 신청했지만 아직 지급되지 않은 출금이 있는지 */
    boolean withdrawalInProgress(long userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from withdrawals where user_id = ? and status = 'REQUESTED')",
                Boolean.class, userId));
    }

    /** id 순 (여러 팀을 잠글 때 순서가 늘 같게) */
    List<MyTeam> teams(long userId) {
        return jdbc.query("""
                select t.id, t.name, m.role = 'LEADER' as leader,
                       (select count(*) from team_members x where x.team_id = t.id) as members,
                       exists (select 1 from contracts c left join market_profiles p on p.id = c.profile_id
                                where c.workspace_team_id = t.id or c.team_id = t.id or p.team_id = t.id) as contracted
                  from team_members m join teams t on t.id = m.team_id
                 where m.user_id = ? order by t.id
                """, (rs, i) -> new MyTeam(rs.getLong("id"), rs.getString("name"), rs.getBoolean("leader"),
                rs.getInt("members"), rs.getBoolean("contracted")), userId);
    }

    /** 아무도 남지 않는데 외주 기록 때문에 못 지우는 팀: 보관하고 마켓에서 내려요 */
    void closeTeam(long teamId) {
        jdbc.update("update teams set archived_at = coalesce(archived_at, now()) where id = ?", teamId);
        jdbc.update("""
                update market_profiles set is_public = false, available = false, direct_token = null, updated_at = now()
                 where team_id = ?""", teamId);
        stopSelling("p.team_id = ?", teamId);
    }

    /** 마켓에서 나로 새 일이 시작되지 않게 해요. 끝난 외주와 후기는 상대의 기록이라 그대로 둬요 */
    void closeMarket(long userId) {
        jdbc.update("""
                update client_requests set status = 'CLOSED', closed_at = coalesce(closed_at, now()), updated_at = now()
                 where client_id = ? and status = 'OPEN'""", userId);
        jdbc.update("update quotes set status = 'EXPIRED' where client_id = ? and status in ('DRAFT', 'SENT')", userId);
        // 누구였는지 알 수 있는 소개 · 사진도 지워요
        jdbc.update("""
                update market_profiles
                   set is_public = false, available = false, direct_token = null, headline = null, bio = null,
                       avatar_url = null, updated_at = now()
                 where user_id = ?""", userId);
        stopSelling("p.user_id = ?", userId);
        jdbc.update("update studio_inbox set client_name = null, client_contact = null where client_id = ?", userId);
        // 지급이 끝난 출금 기록(withdrawals)은 거래 기록이라 남기고, 등록해 둔 계좌만 지워요
        jdbc.update("delete from withdrawal_accounts where user_id = ?", userId);
    }

    private void stopSelling(String owner, long id) {
        String mine = " in (select p.id from market_profiles p where " + owner + ")";
        jdbc.update("update services set status = 'PAUSED', updated_at = now() where status = 'PUBLISHED' and profile_id"
                + mine, id);
        jdbc.update("update request_applications set status = 'WITHDRAWN', updated_at = now()"
                + " where status in ('PENDING', 'ON_HOLD') and profile_id" + mine, id);
        jdbc.update("update quotes set status = 'EXPIRED' where status in ('DRAFT', 'SENT') and profile_id" + mine, id);
    }

    /** 팀마다 따로 정한 이름 · 사진을 지우고, 지울 사진 파일의 위치를 돌려줘요 */
    List<String> deleteTeamProfiles(long userId) {
        return jdbc.queryForList("delete from team_member_profiles where user_id = ? returning avatar_storage_key",
                String.class, userId).stream().filter(Objects::nonNull).toList();
    }

    /** 나만 보던 것 · 연락처가 든 것을 지워요 */
    void deletePersonal(long userId, String email) {
        if (TableCheck.exists(jdbc, "orbit.push_subscriptions")) {
            jdbc.update("delete from orbit.push_subscriptions where user_id = ?", userId);
        }
        if (TableCheck.exists(jdbc, "orbit.phone_passes")) {
            jdbc.update("delete from orbit.phone_passes where user_id = ?", userId);
        }
        for (String table : List.of("notifications", "notification_settings", "push_tokens", "cloud_favorites")) {
            jdbc.update("delete from " + table + " where user_id = ?", userId);
        }
        // 여행 도우미와 나눈 대화. 나만 보던 것이라 팀이 남아도 지워요
        if (TableCheck.exists(jdbc, "orbit.trip_chat_messages")) {
            jdbc.update("delete from orbit.trip_chat_messages where user_id = ?", userId);
        }
        // 내가 받은 커뮤니티 알림. V98 이 아직 없는 DB 에서도 탈퇴는 돼야 해서 표가 있을 때만 지워요
        if (TableCheck.exists(jdbc, "community.community_notifications")) {
            jdbc.update("delete from community.community_notifications where user_id = ?", userId);
        }
        // 내가 한 팔로우와 나를 한 팔로우. 서로 팔로우한 두 사람이 함께 탈퇴해도 멈추지 않게 번호 순으로 잠그고 지워요
        if (TableCheck.exists(jdbc, "community.member_follows")) {
            jdbc.queryForList("select id from community.member_follows where follower_id = ? or target_id = ? "
                    + "order by id for update", Long.class, userId, userId);
            jdbc.update("delete from community.member_follows where follower_id = ? or target_id = ?", userId, userId);
        }
        jdbc.update("delete from team_join_requests where user_id = ? and status = 'PENDING'", userId);
        jdbc.update("delete from email_verifications where user_id = ? or email = ?", userId, email);
    }

    /** 회원 행에서 누구인지 알 수 있는 값을 모두 지워요. 이메일이 비어서 같은 이메일로 새로 가입할 수 있어요 */
    void anonymize(long userId, String placeholderEmail, String name) {
        jdbc.update("""
                update users set email = ?, name = ?, nickname = null, avatar_url = null, password_hash = null,
                                 email_verified_at = null, updated_at = now()
                 where id = ?""", placeholderEmail, name, userId);
        // 커뮤니티 이름은 겹칠 수 없어서 번호를 붙여요
        String clearAvatar = TableCheck.hasColumn(jdbc, "community.community_profiles", "avatar")
                ? "avatar = null, " : "";
        jdbc.update("update community.community_profiles set " + clearAvatar + "nickname = ?, updated_at = now() where user_id = ?",
                "탈퇴회원" + userId, userId);
    }

    void insert(long userId, Reason reason, String detail) {
        jdbc.update("insert into account_withdrawals (user_id, reason, detail) values (?, ?, ?)",
                userId, reason.name(), detail);
    }
}
