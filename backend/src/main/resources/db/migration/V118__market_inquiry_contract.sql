-- 외주 화면의 "도움이 필요해요" (12/28). 따로 있던 분쟁 신청을 문의 사항 하나로 합쳐요.
--   contract_id   어느 외주에서 보낸 문의인지 (null 이면 문의 사항 메뉴에서 보낸 보통 문의)
--   step          보낼 때 하고 있던 단계 이름
--   dispute_id    이 문의 때문에 자동 확정을 멈췄으면 그 기록. disputes 가 OPEN 인 동안 돈이 지급되지 않아요
alter table market.market_inquiries
    add column contract_id bigint references market.contracts (id) on delete set null,
    add column step        varchar(200),
    add column dispute_id  bigint references market.disputes (id) on delete set null;
create index market_inquiries_contract_idx on market.market_inquiries (contract_id) where contract_id is not null;
create unique index market_inquiries_dispute_key on market.market_inquiries (dispute_id) where dispute_id is not null;
comment on column market.market_inquiries.contract_id is '외주 화면에서 보냈으면 그 외주';
comment on column market.market_inquiries.step is '보낼 때 하고 있던 단계 (예: 2단계 · 개발)';
comment on column market.market_inquiries.dispute_id is '자동 확정을 멈춘 기록. 이 줄이 OPEN 인 동안 멈춰 있어요';
comment on table market.disputes is '자동 확정을 멈춘 기록. 화면에는 문의 사항으로 보여요 (V117)';

-- 아직 열려 있던 분쟁은 문의로 옮겨서 관리자가 한 곳에서 보게 해요 (끝난 분쟁은 외주 화면에 그대로 남아요)
insert into market.market_inquiries (user_id, role, category, title, body, contract_id, step, dispute_id, created_at)
select d.opened_by,
       case when d.opened_by = c.client_id then 'CLIENT' else 'WORKER' end,
       'CONTRACT',
       case d.reason
           when 'NO_APPROVAL' then '작업물을 보냈는데 확정해 주지 않아요'
           when 'NO_RESPONSE' then '연락이 되지 않아요'
           when 'REVISION_LIMIT' then '정한 횟수를 넘겨 계속 고쳐 달라고 해요'
           when 'QUALITY' then '작업물이 약속과 달라요'
           when 'NO_PAYMENT' then '결제나 송금을 하지 않아요'
           else '다른 문제가 있어요' end,
       coalesce(nullif(left(btrim(d.detail), 2000), ''), '(적은 내용이 없어요)'),
       d.contract_id, left(m.title, 200), d.id, d.created_at
  from market.disputes d
  join market.contracts c on c.id = d.contract_id
  left join market.milestones m on m.id = d.milestone_id
 where d.status = 'OPEN' and d.opened_by is not null;
