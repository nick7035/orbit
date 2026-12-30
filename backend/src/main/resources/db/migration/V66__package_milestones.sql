-- 서비스 패키지에도 단계 (예: 스탠다드 = 시안 40% → 최종 60%). 주문하면 이 단계대로 외주 단계가 만들어져요.
-- 비어 있으면 지금처럼 "작업 100%" 한 단계예요. 여러 번 실행해도 안전해요
alter table service_packages add column if not exists milestones jsonb not null default '[]'::jsonb;

comment on column service_packages.milestones is '단계 [{title, ratioPct}] (비율 합 100). 비면 "작업 100%" 한 단계. 마감일은 주문 때 작업 기간을 비율대로 나눠 정해요';
