package com.orbit.cloud;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.cloud.dto.DocumentDtos.DocumentPage;
import com.orbit.cloud.dto.DocumentDtos.DocumentRow;
import com.orbit.cloud.dto.DocumentDtos.DocumentText;
import com.orbit.cloud.dto.DocumentDtos.SavedDocument;
import com.orbit.cloud.storage.StorageService;
import com.orbit.cloud.storage.StorageService.StoredObject;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;

/**
 * 개인 공간의 문서: 클라우드의 .md 파일을 앱에서 쓰고 고쳐요. 설계: docs/개인공간-문서-설계.md 4장
 *
 * <p>저장은 JPA 가 아니라 SQL 로 해요. 잠그기 전에 읽은 JPA 객체는 잠근 뒤에도 옛 값을 주기 때문이에요.
 * 자동 저장이라 업로드와 달리 알림 · 활동 기록 · AI 요약이 따라오지 않아요.
 */
@Service
public class DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);

    static final String FOLDER = "문서";
    static final int MAX_BYTES = 512 * 1024;
    private static final int PAGE = 50;
    private static final int NAME_TRIES = 3;
    private static final String EXT = ".md";
    private static final String MIME = "text/markdown";

    // 목록과 본문에서 맨 위의 발사 폴더인지 함께 확인해요
    private static final String PARENT = """
              left join folders fo on fo.id = f.folder_id
              left join folders p on p.id = fo.parent_id and p.parent_id is null
            """;

    /** 문서의 지금 모습. fresh: 이어서 쓴 30분 안의 버전인지 */
    private record Doc(long id, long teamId, Long folderId, String name, boolean trashed, long versionId,
                       int versionNo, String storageKey, long sizeBytes, String hash, Long writer, boolean fresh,
                       OffsetDateTime savedAt, boolean fixedName) {
    }

    private record Outcome(SavedDocument saved, boolean linked) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final StorageService storage;
    private final TeamLookup teams;
    private final CloudBundles bundles;
    private final CloudFileRepository files;
    private final RetiredBlobs retired;
    private final DocumentSchema schema;
    private final ApplicationEventPublisher events;

    DocumentService(JdbcTemplate jdbc, TransactionTemplate tx, StorageService storage, TeamLookup teams,
                    CloudBundles bundles, CloudFileRepository files, RetiredBlobs retired, DocumentSchema schema,
                    ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.storage = storage;
        this.teams = teams;
        this.bundles = bundles;
        this.files = files;
        this.retired = retired;
        this.schema = schema;
        this.events = events;
    }

    // ------------------------------------------------------------------ 목록 · 만들기

    // 발사 폴더 바로 아래에서 AI 도구가 찾는 두 이름만 고정해요
    private static boolean fixedName(String name, String parent) {
        return CloudBundles.LAUNCHPAD_ROOT.equals(parent)
                && ("시작하기.md".equals(name) || "프롬프트.md".equals(name));
    }

    public DocumentPage list(long teamId, long userId, String q, String before, boolean favorite) {
        requirePersonal(teamId, userId);
        List<Object> args = new ArrayList<>(List.of(teamId));
        StringBuilder where = new StringBuilder();
        String join = "";
        String order = " order by v.created_at desc, f.id desc limit " + (PAGE + 1);
        if (favorite) {
            join = " join cloud_favorites cf on cf.file_id = f.id and cf.user_id = ? ";
            args.addFirst(userId);
            order = " order by cf.created_at desc, f.id desc";
        } else if (q != null && !q.isBlank()) {
            where.append(" and lower(f.name) like lower(?) escape '\\'");
            args.add("%" + q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (!favorite && before != null && !before.isBlank()) {
            where.append(" and (v.created_at, f.id) < (?, ?)");
            args.addAll(cursor(before));
        }
        List<DocumentRow> rows = jdbc.query("""
                select f.id, f.name, f.folder_id, fo.name as folder_name, p.name as parent_name,
                       v.size_bytes, v.created_at
                  from files f
                  join file_versions v on v.id = f.current_version_id
                """ + PARENT + join + """
                 where f.team_id = ? and f.deleted_at is null and lower(f.name) like '%.md'""" + where + order,
                (rs, i) -> new DocumentRow(rs.getLong("id"), rs.getString("name"),
                        rs.getObject("folder_id", Long.class), rs.getString("folder_name"),
                        fixedName(rs.getString("name"), rs.getString("parent_name")), rs.getLong("size_bytes"),
                        rs.getObject("created_at", OffsetDateTime.class)), args.toArray());
        if (favorite || rows.size() <= PAGE) {
            return new DocumentPage(rows, null);
        }
        DocumentRow last = rows.get(PAGE - 1);
        long micros = ChronoUnit.MICROS.between(Instant.EPOCH, last.updatedAt().toInstant());
        return new DocumentPage(List.copyOf(rows.subList(0, PAGE)), micros + "_" + last.id());
    }

    private static List<Object> cursor(String before) {
        try {
            int cut = before.indexOf('_');
            OffsetDateTime at = Instant.EPOCH.plus(Long.parseLong(before.substring(0, cut)), ChronoUnit.MICROS)
                    .atOffset(ZoneOffset.UTC);
            // 너무 먼 시각은 DB 오류가 되니 여기서 막아요
            if (at.getYear() < 2000 || at.getYear() > 9999) {
                throw new IllegalArgumentException();
            }
            return List.of(at, Long.parseLong(before.substring(cut + 1)));
        } catch (RuntimeException e) {
            throw ApiException.badRequest("목록 위치가 올바르지 않아요.");
        }
    }

    /** 문서 만들기. 같은 이름이 있으면 "제목 (2).md" 처럼 비어 있는 이름을 써요 */
    public DocumentText create(long teamId, long userId, Long requested, String title, boolean toRoot, String text) {
        requirePersonal(teamId, userId);
        String name = fileName(title);
        byte[] bytes = text == null ? new byte[0] : encode(text);
        StoredObject stored = storage.save(new ByteArrayInputStream(bytes));
        long[] made = {0};
        try {
            tx.executeWithoutResult(status -> {
                Long folderId = toRoot ? null : requested;
                if (!toRoot && requested == null) {
                    folderId = bundles.topFolder(teamId, userId, FOLDER);
                } else if (folderId != null && jdbc.queryForList(
                        "select id from folders where id = ? and team_id = ? and deleted_at is null for key share",
                        Long.class, folderId, teamId).isEmpty()) {
                    throw ApiException.notFound("폴더");
                }
                String free = files.lockFreeName(teamId, folderId, name);
                long fileId = jdbc.queryForObject("insert into files (team_id, folder_id, name, uploaded_by) "
                        + "values (?, ?, ?, ?) returning id", Long.class, teamId, folderId, free, userId);
                insertVersion(fileId, 1, stored, CloudService.sha256(bytes), userId, text == null);
                made[0] = fileId;
            });
        } catch (RuntimeException e) {
            deleteUnused(made[0], stored.key());
            throw e;
        }
        return read(made[0], userId, null);
    }

    private static String fileName(String title) {
        String raw = title == null || title.isBlank() ? "제목 없음" : title.strip();
        if (raw.contains("/") || raw.contains("\\")) {
            // cleanName 은 앞을 잘라 버려서 "12/25 회의" 가 "25 회의" 가 돼요
            throw ApiException.badRequest("제목에는 / 와 \\ 를 쓸 수 없어요.");
        }
        return CloudService.cleanName(isMarkdown(raw) ? raw : raw + EXT, 255);
    }

    // ------------------------------------------------------------------ 읽기

    public DocumentText read(long fileId, long userId, Long versionId) {
        Doc doc = requireDoc(fileId, userId);
        boolean old = versionId != null && versionId != doc.versionId();
        if (old) {
            doc = find(fileId, versionId);
            if (doc == null) {
                throw ApiException.notFound("파일 버전");
            }
        }
        if (doc.sizeBytes() > MAX_BYTES) {
            return text(doc, null, null, "TOO_LARGE");
        }
        byte[] bytes = load(doc);
        String hash = CloudService.sha256(bytes);
        if (doc.hash() == null) {
            // 예전에 올린 파일은 비어 있어요. 올린 버전은 내용이 바뀌지 않아서 지금 채워도 맞아요
            jdbc.update("update file_versions set content_hash = ? where id = ? and content_hash is null",
                    hash, doc.versionId());
        }
        String reason = doc.trashed() ? "TRASHED" : old ? "OLD_VERSION" : null;
        try {
            return text(doc, StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(), hash,
                    reason);
        } catch (CharacterCodingException e) {
            return text(doc, new String(bytes, StandardCharsets.UTF_8), hash, "NOT_UTF8");
        }
    }

    private static DocumentText text(Doc doc, String text, String hash, String reason) {
        return new DocumentText(doc.id(), doc.name(), doc.folderId(), doc.fixedName(), doc.versionId(), doc.versionNo(),
                text, hash, reason == null, reason, doc.savedAt());
    }

    private byte[] load(Doc doc) {
        try (InputStream in = storage.load(doc.storageKey()).getInputStream()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ------------------------------------------------------------------ 저장

    /**
     * 글 저장. 고치기 시작한 글(baseHash)이 지금 글과 다르면 덮지 않고 409.
     * 내용을 저장소에 먼저 쓰고 DB 를 고쳐요. 버전에 연결되지 않은 내용은 성공이든 실패든 지워요.
     */
    public SavedDocument save(long fileId, long userId, String text, String baseHash, boolean newVersion) {
        byte[] bytes = encode(text);
        String hash = CloudService.sha256(bytes);
        Doc doc = requireDoc(fileId, userId);
        requireActive(doc);
        if (hash.equals(doc.hash())) {
            return saved(doc, hash); // 응답만 못 받고 다시 보낸 경우
        }
        StoredObject stored = storage.save(new ByteArrayInputStream(bytes));
        Outcome done = null;
        try {
            for (int i = 0; done == null; i++) {
                if (i == NAME_TRIES) {
                    throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "DOC_BUSY",
                            "다른 곳에서 이 문서를 옮기는 중이에요. 잠시 뒤 다시 저장해 주세요.");
                }
                Doc seen = i == 0 ? doc : requireDoc(fileId, userId);
                done = tx.execute(status -> write(seen, userId, stored, hash, baseHash, newVersion));
            }
            return done.saved();
        } finally {
            if (done == null) {
                deleteUnused(fileId, stored.key());
            } else if (!done.linked()) {
                storage.deleteQuietly(stored.key());
            }
        }
    }

    /**
     * 트랜잭션 안에서. 이름을 먼저, 파일 행을 다음에 잠가요 (같은 이름으로 올리는 CloudService.upload 와 같은 순서).
     *
     * @return 그사이 이름이나 폴더가 바뀌어 잠금을 다시 잡아야 하면 null
     */
    private Outcome write(Doc seen, long userId, StoredObject stored, String hash, String baseHash,
                          boolean newVersion) {
        files.lockName(seen.teamId(), seen.folderId(), seen.name());
        if (jdbc.queryForList("select id from files where id = ? for update", Long.class, seen.id()).isEmpty()) {
            throw ApiException.notFound("파일");
        }
        Doc now = find(seen.id(), null);
        if (now == null) {
            throw ApiException.notFound("파일 내용");
        }
        if (!now.name().equals(seen.name()) || !Objects.equals(now.folderId(), seen.folderId())) {
            return null;
        }
        requireActive(now);
        String current = now.hash() != null ? now.hash() : hashOf(now);
        if (current.equals(hash)) {
            return new Outcome(saved(now, hash), false);
        }
        if (!current.equals(baseHash)) {
            throw new ApiException(HttpStatus.CONFLICT, "DOC_CHANGED", "다른 창에서 이 문서를 고쳤어요.");
        }
        if (now.fresh() && !newVersion && Objects.equals(now.writer(), userId)) {
            jdbc.update("""
                    update file_versions set storage_key = ?, size_bytes = ?, content_hash = ?, mime_type = ?,
                                             created_at = now()
                     where id = ?""", stored.key(), stored.sizeBytes(), hash, MIME, now.versionId());
            retired.retire(now.storageKey());
        } else {
            int next = jdbc.queryForObject("select max(version_no) + 1 from file_versions where file_id = ?",
                    Integer.class, now.id());
            insertVersion(now.id(), next, stored, hash, userId, true);
        }
        Doc after = find(now.id(), null);
        events.publishEvent(new CloudFileEdited(now.teamId(), now.id(), after.versionId()));
        return new Outcome(saved(after, hash), true);
    }

    private void insertVersion(long fileId, int versionNo, StoredObject stored, String hash, long userId,
                               boolean editing) {
        Long version = jdbc.queryForObject("""
                insert into file_versions (file_id, version_no, storage_key, size_bytes, mime_type, content_hash,
                                           uploaded_by, edit_started_at)
                values (?, ?, ?, ?, ?, ?, ?, case when ? then now() end) returning id""",
                Long.class, fileId, versionNo, stored.key(), stored.sizeBytes(), MIME, hash, userId, editing);
        jdbc.update("update files set current_version_id = ? where id = ?", version, fileId);
    }

    private static SavedDocument saved(Doc doc, String hash) {
        return new SavedDocument(hash, doc.versionId(), doc.versionNo(), doc.savedAt());
    }

    private static byte[] encode(String text) {
        ByteBuffer out;
        try {
            // String.getBytes 는 짝이 없는 글자를 조용히 ? 로 바꿔요
            out = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text));
        } catch (CharacterCodingException e) {
            throw ApiException.badRequest("저장할 수 없는 글자가 있어요.");
        }
        if (out.remaining() > MAX_BYTES) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "DOC_TOO_LARGE",
                    "문서가 너무 커요 (512KB 까지). 나눠서 저장해 주세요.");
        }
        byte[] bytes = new byte[out.remaining()];
        out.get(bytes);
        return bytes;
    }

    private String hashOf(Doc doc) {
        try (InputStream in = storage.load(doc.storageKey()).getInputStream()) {
            return CloudService.sha256(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 실패한 저장의 내용을 지워요. 커밋됐는지 모르는 실패도 있어서, 버전이 쓰고 있지 않은 것을 확인하고 지워요 */
    private void deleteUnused(long fileId, String storageKey) {
        try {
            if (Boolean.FALSE.equals(jdbc.queryForObject(
                    "select exists (select 1 from file_versions where file_id = ? and storage_key = ?)",
                    Boolean.class, fileId, storageKey))) {
                storage.deleteQuietly(storageKey);
            }
        } catch (RuntimeException e) {
            log.warn("저장하지 못한 문서 내용을 정리하지 못했어요 ({}): {}", storageKey, e.toString());
        }
    }

    // ------------------------------------------------------------------ 확인

    private void requirePersonal(long teamId, long userId) {
        teams.requireMember(teamId, userId);
        if (!teams.isPersonal(teamId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "DOCS_PERSONAL_ONLY", "문서는 개인 공간에서만 쓸 수 있어요.");
        }
        if (!schema.ready()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "DOCS_NOT_READY", "문서 기능을 준비하고 있어요.");
        }
    }

    private Doc requireDoc(long fileId, long userId) {
        Long teamId = jdbc.queryForList("select team_id from files where id = ?", Long.class, fileId)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("파일"));
        requirePersonal(teamId, userId);
        Doc doc = find(fileId, null);
        if (doc == null) {
            throw ApiException.notFound("파일 내용");
        }
        if (!isMarkdown(doc.name())) {
            throw ApiException.badRequest(".md 파일만 문서로 열 수 있어요.");
        }
        return doc;
    }

    private static void requireActive(Doc doc) {
        if (doc.trashed()) {
            throw new ApiException(HttpStatus.CONFLICT, "DOC_TRASHED", "휴지통에 있는 문서예요. 되돌린 뒤 저장해 주세요.");
        }
    }

    private static boolean isMarkdown(String name) {
        return name.toLowerCase(Locale.ROOT).endsWith(EXT);
    }

    /** versionId 가 null 이면 지금 버전. 없으면 null */
    private Doc find(long fileId, Long versionId) {
        return jdbc.query("""
                select f.id, f.team_id, f.folder_id, f.name, p.name as parent_name, f.deleted_at is not null as trashed,
                       v.id as version_id, v.version_no, v.storage_key, v.size_bytes, v.content_hash, v.uploaded_by,
                       coalesce(v.edit_started_at > now() - interval '30 minutes', false) as fresh, v.created_at
                  from files f join file_versions v on v.file_id = f.id and v.id = coalesce(?, f.current_version_id)
                """ + PARENT + " where f.id = ?",
                (rs, i) -> new Doc(rs.getLong("id"), rs.getLong("team_id"), rs.getObject("folder_id", Long.class),
                        rs.getString("name"), rs.getBoolean("trashed"), rs.getLong("version_id"),
                        rs.getInt("version_no"), rs.getString("storage_key"), rs.getLong("size_bytes"),
                        rs.getString("content_hash"), rs.getObject("uploaded_by", Long.class),
                        rs.getBoolean("fresh"), rs.getObject("created_at", OffsetDateTime.class),
                        fixedName(rs.getString("name"), rs.getString("parent_name"))), versionId, fileId)
                .stream().findFirst().orElse(null);
    }
}
