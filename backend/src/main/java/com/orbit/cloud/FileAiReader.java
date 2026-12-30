package com.orbit.cloud;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import com.orbit.cloud.dto.CloudDtos.FileAi;
import com.orbit.common.TableCheck;

/**
 * files 의 AI 요약 칸(ai_summary, ai_tags, ai_status …)을 읽어 화면에 줄 모양(FileAi)으로 바꿔요.
 * 파일 목록(CloudService)과 AI 요약(FileAiService)이 같이 써요.
 */
@Component
public class FileAiReader {

    /**
     * 요약하는 확장자: 문서와 글만 (설정·스타일·스크립트·로그·코드는 요약할 가치가 적어서 빼요).
     * AI 서버(ai-server/app/extract.py)와 같이 고쳐야 해요
     */
    public static final Set<String> SUMMARY_EXT = Set.of(
            "pdf", "docx", "pptx", "xlsx", "hwpx",
            "txt", "md", "csv", "tsv");

    /** 이 이름의 파일이 요약하는 형식인지 (크기는 상관없어요) */
    public static boolean summarizable(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot >= 0 && SUMMARY_EXT.contains(fileName.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final TableCheck schema;

    public FileAiReader(JdbcTemplate jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
        this.schema = new TableCheck("files.ai_status", "AI 자료 요약", this::columnExists, Clock.systemUTC());
    }

    /**
     * DB 에 자료 요약 칸(V21__file_ai_summary.sql 의 files.ai_status 등)이 있는지.
     * 공용 DB 는 머지 전 마이그레이션을 실행하지 않아서(FLYWAY_ENABLED=false) 없을 수 있어요.
     * 없으면 파일 목록은 AI 요약 없이 그대로 보여 주고, 요약 기능만 쉬어요.
     */
    public boolean schemaReady() {
        return schema.ready();
    }

    private boolean columnExists() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from information_schema.columns
                                where table_schema = current_schema() and table_name = 'files'
                                  and column_name = 'ai_status')
                """, Boolean.class));
    }

    private static final String SELECT = """
            select id, name, ai_status, ai_summary, ai_error, ai_version_id, current_version_id,
                   case when jsonb_typeof(ai_tags) = 'array'
                        then array(select jsonb_array_elements_text(ai_tags)) end as tags
              from files""";

    public Map<Long, FileAi> read(Collection<Long> fileIds) {
        Map<Long, FileAi> out = new HashMap<>();
        if (fileIds.isEmpty() || !schemaReady()) {
            return out;
        }
        named.query(SELECT + " where id in (:ids)", Map.of("ids", fileIds),
                (ResultSet rs) -> {
                    out.put(rs.getLong("id"), toFileAi(rs));
                });
        return out;
    }

    public FileAi read(long fileId) {
        return read(List.of(fileId)).getOrDefault(fileId, FileAi.NONE); // 없는 파일일 때만 NONE
    }

    /** 이 태그가 붙은 팀 파일 id (휴지통 제외, 이름순) */
    public List<Long> fileIdsWithTag(long teamId, String tag) {
        if (!schemaReady()) {
            return List.of();
        }
        return jdbc.queryForList("""
                select id from files
                 where team_id = ? and deleted_at is null and ai_tags @> jsonb_build_array(?::text)
                 order by name
                """, Long.class, teamId, tag);
    }

    static FileAi toFileAi(ResultSet rs) throws SQLException {
        String status = rs.getString("ai_status");
        String summary = rs.getString("ai_summary");
        List<String> lines = summary == null || summary.isBlank() ? List.of()
                : Arrays.stream(summary.split("\n")).map(String::strip).filter(s -> !s.isEmpty()).toList();
        Array arr = rs.getArray("tags");
        List<String> tags = arr == null ? List.of() : Arrays.asList((String[]) arr.getArray());
        Long summarized = (Long) rs.getObject("ai_version_id");
        Long current = (Long) rs.getObject("current_version_id");
        // 비어 있으면 요약한 뒤에 문서 화면에서 글을 고친 거예요 (FileAiRepository.markEdited)
        boolean stale = !lines.isEmpty() && !Objects.equals(summarized, current);
        boolean summarizable = summarizable(rs.getString("name"));
        if (status == null && lines.isEmpty()) {
            return FileAi.none(summarizable);
        }
        return new FileAi(status, lines, tags, stale, rs.getString("ai_error"), summarizable);
    }
}
