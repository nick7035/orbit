package com.orbit.push;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;
import com.orbit.common.auth.UserTokens;

@Repository
class PushSubscriptionRepository {
    private final JdbcTemplate jdbc;
    private final UserTokens tokens;
    private final TableCheck table;

    PushSubscriptionRepository(JdbcTemplate jdbc, UserTokens tokens, Clock clock) {
        this.jdbc = jdbc;
        this.tokens = tokens;
        table = new TableCheck("push_subscriptions", "휴대폰 알림",
                () -> TableCheck.exists(jdbc, "orbit.push_subscriptions"), clock);
    }

    boolean ready() {
        return table.ready() && tokens.ready();
    }

    long save(UserTokens.Session session, PushController.Subscription s, String key) {
        long user = session.userId();
        long id = jdbc.queryForObject("""
                insert into push_subscriptions(user_id, endpoint, p256dh, auth, server_key, token_version, expires_at)
                values (?, ?, ?, ?, ?, ?, ?)
                on conflict (endpoint) do update set user_id = excluded.user_id, p256dh = excluded.p256dh,
                    auth = excluded.auth, server_key = excluded.server_key, token_version = excluded.token_version,
                    expires_at = excluded.expires_at, updated_at = clock_timestamp()
                returning id""", Long.class, user, s.endpoint(), s.p256dh(), s.auth(), key, session.version(),
                OffsetDateTime.ofInstant(session.expiresAt(), ZoneOffset.UTC));
        jdbc.update("""
                with oldest as materialized (
                    select id from push_subscriptions where user_id = ? and id <> ?
                    order by updated_at, id
                    limit (select greatest(count(*) - 10, 0) from push_subscriptions where user_id = ?)
                    for update skip locked)
                delete from push_subscriptions s using oldest where s.id = oldest.id""", user, id, user);
        return id;
    }

    void delete(long user, long id) {
        jdbc.update("delete from push_subscriptions where user_id = ? and id = ?", user, id);
    }

    record Device(long id, String endpoint, String p256dh, String auth, OffsetDateTime updated) {}
    record Delivery(int idx, Device device, String team, String actor, boolean meeting) {}

    // 묶음 안에서 아직 안 읽은 것만 남겨요. 재시도도 처음과 같은 조건으로 확인해요.
    List<Delivery> eligible(String batch, String key) {
        return jdbc.query("""
                with jobs as (
                    select * from jsonb_to_recordset(?::jsonb) as j(idx int, uid bigint, team bigint, actor bigint,
                        nid bigint, room bigint, msg bigint, thread bigint, applicant boolean, rejected boolean,
                        device bigint)
                )
                select j.idx, s.id, s.endpoint, s.p256dh, s.auth, s.updated_at,
                       case when exists(select 1 from market.contracts where workspace_team_id = t.id)
                            then '외주 팀' else t.name end,
                       case when j.applicant or exists(select 1 from team_members a
                                     where a.team_id = t.id and a.user_id = j.actor)
                            then member_name(t.id, j.actor) end,
                       r.type = 'MEETING'
                  from jobs j
                  join users u on u.id = j.uid
                  join push_subscriptions s on s.user_id = u.id and s.token_version = u.token_version
                       and s.expires_at > now() and s.server_key = ?
                       and (j.device is null or s.id = j.device)
                  left join teams t on t.id = j.team
                  left join chat_rooms r on r.id = j.room and r.team_id = j.team
                 where (j.team is null or (t.id is not null and (j.rejected or exists(
                           select 1 from team_members where team_id = t.id and user_id = j.uid))))
                   and (j.nid is null or exists(select 1 from notifications n
                           where n.id = j.nid and n.user_id = j.uid and n.read_at is null and not n.silent))
                   and (j.thread is null or exists(select 1 from dm_members d join dm_threads dt on dt.id = d.thread_id
                           where d.thread_id = j.thread and dt.team_id = j.team and d.user_id = j.uid
                             and d.last_read_id < j.msg))
                   and (j.room is null or (r.id is not null and (not r.is_private or exists(
                           select 1 from chat_room_members where room_id = r.id and user_id = j.uid))
                       and exists(select 1 from chat_messages where id = j.msg and room_id = r.id and deleted_at is null)
                       and not exists(select 1 from chat_read_status where room_id = r.id and user_id = j.uid
                                      and last_read_message_id >= j.msg)))
                order by j.idx
                """, (rs, i) -> new Delivery(rs.getInt(1), new Device(rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getObject(6, OffsetDateTime.class)), rs.getString(7), rs.getString(8),
                        rs.getBoolean(9)), batch, key);
    }

    // 늦게 온 응답으로 같은 주소에 다시 등록한 구독을 지우지 않아요.
    void finish(Device d, int status) {
        String sql = switch (status) {
            case 200, 201 -> "update push_subscriptions set last_success_at = now()";
            case 404, 410 -> "delete from push_subscriptions";
            default -> null;
        };
        if (sql != null) jdbc.update(sql + " where id = ? and updated_at = ?", d.id(), d.updated());
    }
}
