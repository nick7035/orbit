-- 즐겨찾기와 일정을 따로: false 면 일정에만 쓰는 장소예요 (지도에는 나오고 즐겨찾기에는 안 나와요)
alter table trip_places add column if not exists favorite boolean not null default true;
