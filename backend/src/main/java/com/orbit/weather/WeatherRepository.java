package com.orbit.weather;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;

/**
 * 팀 날씨 지역 (teams.weather_region, V43).
 * 공용 DB 에 아직 칸이 없으면 읽기는 기본 지역(서울), 바꾸기는 안내와 함께 막아요. 칸이 생기면 1분 안에 켜져요.
 */
@Repository
public class WeatherRepository {

    private final JdbcTemplate jdbc;
    private final TableCheck column;

    public WeatherRepository(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.column = new TableCheck("teams.weather_region", "팀 날씨 지역", this::columnExists, clock);
    }

    public boolean ready() {
        return column.ready();
    }

    private boolean columnExists() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from information_schema.columns
                                where table_schema = current_schema() and table_name = 'teams'
                                  and column_name = 'weather_region')""", Boolean.class));
    }

    /** 팀이 고른 지역. 안 골랐거나 칸이 없으면 빈 값 */
    public Optional<WeatherRegion> region(long teamId) {
        if (!ready()) {
            return Optional.empty();
        }
        List<String> codes = jdbc.queryForList("select weather_region from teams where id = ?", String.class, teamId);
        return codes.isEmpty() ? Optional.empty() : WeatherRegion.find(codes.get(0));
    }

    public void save(long teamId, WeatherRegion region) {
        jdbc.update("update teams set weather_region = ? where id = ?", region.name(), teamId);
    }
}
