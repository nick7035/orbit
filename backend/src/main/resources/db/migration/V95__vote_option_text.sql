-- 투표 선택지 글자 수 제한(200자)을 없애요. 이미 있는 선택지는 그대로예요
alter table vote_options alter column label type text;
