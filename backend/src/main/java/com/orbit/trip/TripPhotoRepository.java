package com.orbit.trip;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;

/** trip_photos 표 읽고 쓰기 (여행 사진첩, V60) */
@Repository
public class TripPhotoRepository {

    private final JdbcTemplate jdbc;
    private final TableCheck table;

    public TripPhotoRepository(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.table = new TableCheck("trip_photos", "여행 사진첩",
                () -> TableCheck.exists(jdbc, "trip_photos"), clock);
    }

    /** V60 을 적용했는지. 아니면 사진첩만 꺼요 */
    public boolean ready() {
        return table.ready();
    }

    public record Photo(long id, long teamId, String token, String storageKey, String mimeType, long sizeBytes,
                        LocalDate takenOn, LocalDateTime takenAt, String caption, Long uploadedBy, Instant createdAt) {
    }

    private static final String COLUMNS = """
            id, team_id, token, storage_key, mime_type, size_bytes, taken_on, taken_at, caption, uploaded_by, created_at
            """;

    private static Photo map(ResultSet rs, int i) throws SQLException {
        Timestamp takenAt = rs.getTimestamp("taken_at");
        Long uploader = rs.getObject("uploaded_by", Long.class);
        return new Photo(rs.getLong("id"), rs.getLong("team_id"), rs.getString("token"), rs.getString("storage_key"),
                rs.getString("mime_type"), rs.getLong("size_bytes"), rs.getDate("taken_on").toLocalDate(),
                takenAt == null ? null : takenAt.toLocalDateTime(), rs.getString("caption"),
                uploader, rs.getTimestamp("created_at").toInstant());
    }

    /** 찍은 날 → 찍은 시각(없으면 뒤) → 올린 순서 */
    public List<Photo> list(long teamId) {
        return jdbc.query("select " + COLUMNS + " from trip_photos where team_id = ?"
                + " order by taken_on, taken_at nulls last, id", TripPhotoRepository::map, teamId);
    }

    public Optional<Photo> find(long teamId, long id) {
        return jdbc.query("select " + COLUMNS + " from trip_photos where team_id = ? and id = ?",
                TripPhotoRepository::map, teamId, id).stream().findFirst();
    }

    public Optional<Photo> byToken(String token) {
        return jdbc.query("select " + COLUMNS + " from trip_photos where token = ?",
                TripPhotoRepository::map, token).stream().findFirst();
    }

    public int count(long teamId) {
        Integer n = jdbc.queryForObject("select count(*) from trip_photos where team_id = ?", Integer.class, teamId);
        return n == null ? 0 : n;
    }

    public long insert(long teamId, String token, String storageKey, String mime, long size, LocalDate takenOn,
                       LocalDateTime takenAt, Long uploadedBy) {
        Long id = jdbc.queryForObject("""
                insert into trip_photos (team_id, token, storage_key, mime_type, size_bytes, taken_on, taken_at, uploaded_by)
                values (?, ?, ?, ?, ?, ?, ?, ?) returning id
                """, Long.class, teamId, token, storageKey, mime, size, Date.valueOf(takenOn),
                takenAt == null ? null : Timestamp.valueOf(takenAt), uploadedBy);
        return id == null ? 0 : id;
    }

    public void updateCaption(long teamId, long id, String caption) {
        jdbc.update("update trip_photos set caption = ? where team_id = ? and id = ?", caption, teamId, id);
    }

    public void updateTakenOn(long teamId, long id, LocalDate takenOn) {
        jdbc.update("update trip_photos set taken_on = ?, taken_at = null where team_id = ? and id = ?",
                Date.valueOf(takenOn), teamId, id);
    }

    public void delete(long teamId, long id) {
        jdbc.update("delete from trip_photos where team_id = ? and id = ?", teamId, id);
    }
}
