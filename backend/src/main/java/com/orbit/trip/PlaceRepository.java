package com.orbit.trip;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;

/**
 * trip_places (저장한 장소) 읽고 쓰기.
 * favorite = true 면 즐겨찾기, false 면 일정에만 쓰는 장소예요. 지도에는 즐겨찾기와 일정에 쓴 장소가 나와요.
 * 둘 다 아닌 행은 지우지 않고 어디에도 안 보이게만 둬요.
 * 칸(V71)이 아직 없는 DB 에서는 저장한 장소를 모두 즐겨찾기로 봐요.
 */
@Repository
public class PlaceRepository {

    private static final String COLUMNS = "team_id, source, external_id, kind, name, category, address, road_address, "
            + "phone, lat, lng, place_url, image_url, saved_by";
    private static final String VALUES = "?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?";

    private final JdbcTemplate jdbc;
    private final TableCheck favoriteColumn;

    public PlaceRepository(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.favoriteColumn = new TableCheck("trip_places.favorite", "여행 · 즐겨찾기와 일정 따로",
                this::favoriteColumnExists, clock);
    }

    private boolean favoriteColumnExists() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from information_schema.columns
                               where table_schema = current_schema()
                                 and table_name = 'trip_places' and column_name = 'favorite')""", Boolean.class));
    }

    /** 즐겨찾기와 일정을 따로 쓸 수 있는지 (V71) */
    public boolean favoriteReady() {
        return favoriteColumn.ready();
    }

    /** 즐겨찾기한 장소 */
    public List<PlaceDtos.Saved> list(long teamId) {
        boolean ready = favoriteReady();
        return query(teamId, ready, ready ? "and p.favorite" : "");
    }

    /** 지도에 보일 장소: 즐겨찾기 + 일정에 쓴 장소 */
    public List<PlaceDtos.Saved> listOnMap(long teamId) {
        boolean ready = favoriteReady();
        return query(teamId, ready, ready
                ? "and (p.favorite or exists (select 1 from trip_schedule_items s "
                        + "where s.team_id = p.team_id and s.place_id = p.id))"
                : "");
    }

    private List<PlaceDtos.Saved> query(long teamId, boolean ready, String filter) {
        return jdbc.query("""
                select p.id, p.source, p.external_id, p.kind, p.name, p.category, p.phone, p.address, p.road_address,
                       p.lat, p.lng, p.place_url, p.image_url,
                       member_name(p.team_id, u.id) as saved_by_name,
                       (select count(*) from trip_schedule_items s where s.place_id = p.id) as schedule_count,
                       %s as favorite
                  from trip_places p left join users u on u.id = p.saved_by
                 where p.team_id = ? %s
                 order by p.created_at desc, p.id desc""".formatted(ready ? "p.favorite" : "true", filter),
                (rs, i) -> new PlaceDtos.Saved(rs.getLong("id"), rs.getString("source"), rs.getString("external_id"),
                        rs.getString("kind"), rs.getString("name"), rs.getString("category"), rs.getString("phone"),
                        rs.getString("address"), rs.getString("road_address"), (Double) rs.getObject("lat"),
                        (Double) rs.getObject("lng"), rs.getString("place_url"), rs.getString("image_url"),
                        rs.getString("saved_by_name"), rs.getInt("schedule_count"), rs.getBoolean("favorite")), teamId);
    }

    /** (출처, 외부 id) → 즐겨찾기 id */
    public Map<String, Long> savedIds(long teamId) {
        Map<String, Long> out = new java.util.HashMap<>();
        jdbc.query("select id, source, external_id from trip_places where team_id = ?"
                        + (favoriteReady() ? " and favorite" : ""),
                rs -> {
                    out.put(rs.getString("source") + ":" + rs.getString("external_id"), rs.getLong("id"));
                }, teamId);
        return out;
    }

    /** 즐겨찾기 수 */
    public int count(long teamId) {
        Integer n = jdbc.queryForObject("select count(*) from trip_places where team_id = ?"
                + (favoriteReady() ? " and favorite" : ""), Integer.class, teamId);
        return n == null ? 0 : n;
    }

    /**
     * 즐겨찾기에 저장 (여러 번 눌러도 하나만).
     * 일정에만 쓰던 장소면 지금 누른 사람이 새로 저장한 것으로 바꿔요. 이미 즐겨찾기면 아무것도 안 바뀌어요.
     */
    public void save(long teamId, long userId, PlaceDtos.SaveRequest r) {
        String sql = favoriteReady()
                ? "insert into trip_places (" + COLUMNS + ", favorite) values (" + VALUES + ", true) " + """
                        on conflict (team_id, source, external_id) do update
                           set favorite = true, saved_by = excluded.saved_by, created_at = now(),
                               kind = excluded.kind, name = excluded.name, category = excluded.category,
                               address = excluded.address, road_address = excluded.road_address, phone = excluded.phone,
                               lat = excluded.lat, lng = excluded.lng, place_url = excluded.place_url,
                               image_url = coalesce(excluded.image_url, trip_places.image_url)
                         where not trip_places.favorite"""
                : "insert into trip_places (" + COLUMNS + ") values (" + VALUES + ") "
                        + "on conflict (team_id, source, external_id) do nothing";
        jdbc.update(sql, values(teamId, userId, r));
    }

    /** 일정에 쓸 장소의 id. 없으면 즐겨찾기가 아닌 장소로 만들고, 있으면 그대로 써요 */
    public long saveForSchedule(long teamId, long userId, PlaceDtos.SaveRequest r) {
        String insert = favoriteReady()
                ? "insert into trip_places (" + COLUMNS + ", favorite) values (" + VALUES + ", false)"
                : "insert into trip_places (" + COLUMNS + ") values (" + VALUES + ")";
        // 값은 안 바꾸는 update 로 행을 잠가요. 일정이 커밋되기 전에 다른 사람이 이 장소를 지우지 못하게요
        return jdbc.queryForObject(insert
                        + " on conflict (team_id, source, external_id) do update set name = trip_places.name returning id",
                Long.class, values(teamId, userId, r));
    }

    /** COLUMNS 순서대로 넣을 값 */
    private static Object[] values(long teamId, long userId, PlaceDtos.SaveRequest r) {
        return new Object[] {teamId, r.source(), r.externalId(), r.kind(), r.name().strip(), blank(r.category()),
                blank(r.address()), blank(r.roadAddress()), blank(r.phone()), r.lat(), r.lng(),
                blank(r.placeUrl()), blank(r.imageUrl()), userId};
    }

    /** 즐겨찾기에서 빼기. 일정에 쓰는 장소는 지도에 남아요. 칸이 없으면 장소를 지워요 */
    public void unfavorite(long teamId, long id) {
        if (!favoriteReady()) {
            delete(teamId, id);
            return;
        }
        jdbc.update("update trip_places set favorite = false where team_id = ? and id = ?", teamId, id);
    }

    public Optional<Long> find(long teamId, long id) {
        return jdbc.queryForList("select id from trip_places where team_id = ? and id = ?", Long.class, teamId, id)
                .stream().findFirst();
    }

    /** 장소를 잠가요. 잠근 동안에는 이 장소로 새 일정을 넣지 못해요 */
    public void lock(long teamId, long id) {
        jdbc.queryForList("select id from trip_places where team_id = ? and id = ? for update", Long.class, teamId, id);
    }

    /** 이 장소로 넣은 일정을 잠그고 id 를 돌려줘요 */
    public List<Long> lockSchedulesOf(long teamId, long placeId) {
        return jdbc.queryForList("select id from trip_schedule_items where team_id = ? and place_id = ? order by id for update",
                Long.class, teamId, placeId);
    }

    /** 이 장소로 넣은 일정 지우기 */
    public int deleteSchedulesOf(long teamId, long placeId) {
        return jdbc.update("delete from trip_schedule_items where team_id = ? and place_id = ?", teamId, placeId);
    }

    /** 일정의 장소 연결은 FK(on delete set null)로 풀려요. 직접 입력한 장소 이름은 일정에 남아요 */
    public void delete(long teamId, long id) {
        jdbc.update("delete from trip_places where team_id = ? and id = ?", teamId, id);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
