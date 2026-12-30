-- Orbit 알림과 마켓 알림 나누기 (12/24)
--   Orbit 의 종에는 Orbit 알림만, 마켓의 종에는 마켓 알림(MARKET 으로 시작하는 종류)만 보여요. 설정도 따로예요.
--   MARKET          외주 진행·결제 (끌 수 없어요)
--   MARKET_REQUEST  내 분야에 올라온 새 의뢰
--   MARKET_QUOTE    견적·초대 (받은 견적, 의뢰 초대, 견적 기간이 끝남)
--   MARKET_DEVLOG   진행 일지
alter table orbit.notifications drop constraint notifications_type_check;
alter table orbit.notifications add constraint notifications_type_check
    check (type in ('MENTION', 'TASK', 'COMMIT', 'FILE', 'DEADLINE', 'MEETING', 'TEAM', 'VOTE',
                    'MARKET', 'MARKET_REQUEST', 'MARKET_QUOTE', 'MARKET_DEVLOG'));
alter table orbit.notification_settings drop constraint notification_settings_type_check;
alter table orbit.notification_settings add constraint notification_settings_type_check
    check (type in ('MENTION', 'TASK', 'COMMIT', 'FILE', 'DEADLINE', 'MEETING', 'TEAM', 'VOTE',
                    'MARKET', 'MARKET_REQUEST', 'MARKET_QUOTE', 'MARKET_DEVLOG'));
comment on column orbit.notifications.type is
    '알림 종류: MENTION, TASK, COMMIT, FILE, DEADLINE, MEETING, TEAM, VOTE (Orbit) / MARKET, MARKET_REQUEST, MARKET_QUOTE, MARKET_DEVLOG (마켓)';
comment on column orbit.notification_settings.type is
    '알림 종류: MENTION, TASK, COMMIT, FILE, DEADLINE, MEETING, TEAM, VOTE (Orbit) / MARKET, MARKET_REQUEST, MARKET_QUOTE, MARKET_DEVLOG (마켓)';

-- 이미 온 외주 알림도 새 종류로 나눠요. 팀 공간을 여는 알림은 Orbit 화면으로 가서 Orbit 쪽(팀)에 남겨요
update orbit.notifications
   set type = case when link_url like '/teams/%' then 'TEAM'
                   when title like '새 의뢰가 올라왔어요%' then 'MARKET_REQUEST'
                   when link_url like '/contracts/%?tab=log' or link_url like '/market/devlogs%' then 'MARKET_DEVLOG'
                   when link_url like '/market/requests%' or link_url like '/messages%' or link_url like '/studio%' then 'MARKET_QUOTE'
                   else 'MARKET' end
 where type = 'MARKET';

-- 새 의뢰 알림을 켜고 끈 기록도 다른 알림과 같은 표에 둬요
insert into orbit.notification_settings (user_id, type, site)
select user_id, 'MARKET_REQUEST', enabled from market.request_alert_settings
on conflict (user_id, type) do update set site = excluded.site;
drop table market.request_alert_settings;

-- 마켓 알림의 방해 금지 시간. 줄이 없으면 쓰지 않는 거예요 (Orbit 것은 users.dnd_*).
-- 지금까지는 Orbit 의 방해 금지 시간이 마켓 알림에도 걸렸어서, 쓰던 사람은 그대로 옮겨 와요
create table market.quiet_hours (
    user_id   bigint   primary key references orbit.users (id) on delete cascade,
    dnd_start time     not null,
    dnd_end   time     not null,
    dnd_days  smallint not null check (dnd_days between 0 and 127),
    constraint ck_quiet_hours_range check (dnd_start <> dnd_end)
);
insert into market.quiet_hours (user_id, dnd_start, dnd_end, dnd_days)
select id, dnd_start, dnd_end, dnd_days from orbit.users where dnd_start is not null and dnd_end is not null;
