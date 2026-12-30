package com.orbit.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * 표를 구역(orbit · market · community)으로 나눈 규칙을 파일만 읽어서 확인해요. DB 없이 항상 돌아요.
 * 규칙은 docs/CONTRIBUTING.md 6장에 있어요.
 */
class MigrationFilesTest {

    private static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");
    private static final Path JAVA = Path.of("src/main/java/com/orbit");

    /** 구역을 나눈 마이그레이션 번호. 이 번호까지는 이미 정해졌어요 */
    private static final int SPLIT_VERSION = 72;

    /** current_schema() 를 이미 쓰는 파일 (모두 orbit 표만 봐요). 여기에 더하지 말고 TableCheck.exists 를 써요 */
    private static final Set<String> CURRENT_SCHEMA_FILES = Set.of(
            "auth/EmailVerificationRepository.java",
            "chat/ChatJdbc.java",
            "cloud/FileAiReader.java",
            "common/auth/UserTokens.java",
            "meeting/MeetingService.java",
            "meeting/minutes/MinutesRepository.java",
            "trip/PlaceRepository.java",
            "weather/WeatherRepository.java");

    private static final Pattern FILE_NAME = Pattern.compile("V(\\d+(?:[._]\\d+)*)__.*\\.sql");

    private static final String IDENTIFIER = "(?:\"[^\"]*\"|[\\p{L}\\p{N}_$]+)";
    private static final Pattern CREATE = Pattern.compile(
            "\\bcreate\\s+(?:or\\s+replace\\s+)?(?<temp>(?:(?:global|local)\\s+)?(?:temp|temporary)\\s+)?"
                    + "(?:unlogged\\s+)?(?:recursive\\s+)?(?:materialized\\s+)?"
                    + "(?:table|view|function|type|sequence)\\s+(?:if\\s+not\\s+exists\\s+)?"
                    + "(?<name>" + IDENTIFIER + "(?:\\s*\\.\\s*" + IDENTIFIER + ")?)",
            Pattern.CASE_INSENSITIVE);
    /** 따옴표를 쓴 구역 이름은 소문자여야 같은 구역이에요 */
    private static final Pattern IN_SCHEMA = Pattern.compile(
            "^(?:(?i:orbit|market|community)|\"(?:orbit|market|community)\")\\s*\\..*", Pattern.DOTALL);

    // ── 번호 ────────────────────────────────────────────

    @Test
    void 번호는_겹치지_않아요() throws IOException {
        List<String> versions = versions();
        assertThat(versions).doesNotHaveDuplicates();
    }

    @Test
    void V72_까지는_49_50_을_뺀_70개_그대로예요() throws IOException {
        List<String> old = versions().stream()
                .filter(v -> Integer.parseInt(v.split("\\.")[0]) <= SPLIT_VERSION)
                .toList();
        List<String> expected = IntStream.rangeClosed(1, SPLIT_VERSION)
                .filter(n -> n != 49 && n != 50)
                .mapToObj(String::valueOf)
                .toList();
        assertThat(old)
                .as("V72 보다 작은 번호로 새 파일을 넣으면 안 돼요 (이미 나눈 DB 에서는 public 에 생겨요). V73 부터 써 주세요")
                .containsExactlyInAnyOrderElementsOf(expected);
    }

    // ── 구역 이름 ────────────────────────────────────────

    @Test
    void V73_부터는_만드는_것에_구역을_적어요() throws IOException {
        List<String> problems = new ArrayList<>();
        for (Path file : sqlFiles()) {
            Matcher name = FILE_NAME.matcher(file.getFileName().toString());
            // 번호 없는 파일(R__ 등)도 같은 규칙이에요
            if (name.matches() && Integer.parseInt(name.group(1).split("[._]")[0]) <= SPLIT_VERSION) {
                continue;
            }
            unqualified(Files.readString(file, StandardCharsets.UTF_8))
                    .forEach(created -> problems.add(file.getFileName() + ": " + created));
        }
        assertThat(problems)
                .as("만드는 표·뷰·함수·타입·시퀀스 앞에 orbit. market. community. 중 하나를 적어 주세요")
                .isEmpty();
    }

    @Test
    void 구역이_없는_create_문을_잡아요() {
        assertThat(unqualified("create table devlogs (id bigint);")).containsExactly("devlogs");
        assertThat(unqualified("CREATE TABLE IF NOT EXISTS devlogs (id bigint);")).containsExactly("devlogs");
        assertThat(unqualified("create\n    table\n    if not exists\n    devlogs (id bigint);")).containsExactly("devlogs");
        assertThat(unqualified("create /* 설명 */ table -- 설명\n devlogs (id bigint);")).containsExactly("devlogs");
        assertThat(unqualified("create table public.devlogs (id bigint);")).containsExactly("public.devlogs");
        assertThat(unqualified("create table \"Market\".devlogs (id bigint);")).containsExactly("\"Market\".devlogs");
        assertThat(unqualified("create unlogged table devlogs (id bigint);")).containsExactly("devlogs");
        assertThat(unqualified("create view recent as select 1;")).containsExactly("recent");
        assertThat(unqualified("Create Or Replace View recent as select 1;")).containsExactly("recent");
        assertThat(unqualified("create materialized view recent as select 1;")).containsExactly("recent");
        assertThat(unqualified("create or replace function f() returns int language sql as $$ select 1 $$;"))
                .containsExactly("f");
        assertThat(unqualified("create type mood as enum ('a');")).containsExactly("mood");
        assertThat(unqualified("create sequence if not exists order_no;")).containsExactly("order_no");
        assertThat(unqualified("do $$ begin create table inside (id int); end $$;")).containsExactly("inside");
        assertThat(unqualified("insert into t values ('--'); create table after_dash (id int);"))
                .containsExactly("after_dash");
    }

    @Test
    void 구역을_적었거나_상관없는_문장은_그냥_둬요() {
        assertThat(unqualified("""
                create table market.devlogs (id bigint);
                create table if not exists orbit . notes (id bigint);
                CREATE OR REPLACE VIEW Community.recent as select 1;
                create materialized view "market".stats as select 1;
                create or replace function orbit.f() returns int language sql as $$ select 1 $$;
                create type community.mood as enum ('a');
                create sequence market.order_no;
                create index devlogs_idx on market.devlogs (id);
                create unique index if not exists notes_idx on orbit.notes (id);
                create temp table scratch (id int);
                create temporary table scratch2 (id int);
                create extension if not exists pg_trgm;
                alter table contracts add column memo text;
                -- create table commented_out (id int);
                /* create view commented_out as select 1; /* 겹친 주석 */ create table still_comment (id int); */
                insert into market.devlogs_text values ('create table in_text (id int)');
                """)).isEmpty();
    }

    // ── current_schema() ─────────────────────────────────

    @Test
    void current_schema_를_쓰는_파일이_늘지_않아요() throws IOException {
        Pattern use = Pattern.compile("\\bcurrent_schema\\b", Pattern.CASE_INSENSITIVE);
        Set<String> added = new TreeSet<>();
        try (Stream<Path> files = Files.walk(JAVA)) {
            files.filter(f -> f.toString().endsWith(".java")).forEach(f -> {
                try {
                    if (use.matcher(Files.readString(f, StandardCharsets.UTF_8)).find()) {
                        added.add(JAVA.relativize(f).toString().replace('\\', '/'));
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
        added.removeAll(CURRENT_SCHEMA_FILES);
        assertThat(added)
                .as("current_schema() 는 항상 orbit 이라 market·community 표를 못 찾아요. TableCheck.exists 를 써 주세요")
                .isEmpty();
    }

    // ── 도우미 ──────────────────────────────────────────

    private static List<Path> sqlFiles() throws IOException {
        try (Stream<Path> files = Files.walk(MIGRATIONS)) {
            return files.filter(f -> f.toString().endsWith(".sql")).sorted().toList();
        }
    }

    /** 번호 파일의 번호 (Flyway 처럼 073 = 73, 73.0 = 73, 73_1 = 73.1) */
    private static List<String> versions() throws IOException {
        List<String> out = new ArrayList<>();
        for (Path file : sqlFiles()) {
            Matcher m = FILE_NAME.matcher(file.getFileName().toString());
            if (m.matches()) {
                List<String> parts = new ArrayList<>(Stream.of(m.group(1).split("[._]"))
                        .map(p -> new java.math.BigInteger(p).toString()).toList());
                while (parts.size() > 1 && parts.getLast().equals("0")) {
                    parts.removeLast();
                }
                out.add(String.join(".", parts));
            }
        }
        assertThat(out).as("마이그레이션 폴더를 못 찾았어요 (backend 폴더에서 테스트해 주세요)").isNotEmpty();
        return out;
    }

    /** 구역(orbit·market·community) 없이 만드는 표·뷰·함수·타입·시퀀스 이름 */
    static List<String> unqualified(String sql) {
        List<String> found = new ArrayList<>();
        Matcher m = CREATE.matcher(withoutCommentsAndStrings(sql));
        while (m.find()) {
            if (m.group("temp") == null && !IN_SCHEMA.matcher(m.group("name")).matches()) {
                found.add(m.group("name"));
            }
        }
        return found;
    }

    /** 주석을 지우고 '글' 은 비워요. $$ 안(함수 본문·do 블록)은 그대로 검사해요 */
    private static String withoutCommentsAndStrings(String sql) {
        StringBuilder out = new StringBuilder(sql.length());
        int i = 0;
        while (i < sql.length()) {
            if (sql.startsWith("--", i)) {
                while (i < sql.length() && sql.charAt(i) != '\n') {
                    i++;
                }
            } else if (sql.startsWith("/*", i)) {
                int depth = 0;
                do {
                    if (sql.startsWith("/*", i)) {
                        depth++;
                        i += 2;
                    } else if (sql.startsWith("*/", i)) {
                        depth--;
                        i += 2;
                    } else {
                        i++;
                    }
                } while (depth > 0 && i < sql.length());
                out.append(' ');
            } else if (sql.charAt(i) == '\'') {
                i++;
                while (i < sql.length() && sql.charAt(i) != '\'') {
                    i++;
                }
                i++; // '' 는 빈 글 두 개로 읽혀서 따로 볼 필요가 없어요
                out.append("''");
            } else {
                out.append(sql.charAt(i++));
            }
        }
        return out.toString();
    }
}
