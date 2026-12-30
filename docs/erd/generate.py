"""
docs/erd/comments.txt 하나로 아래 파일들을 다시 만들어요.

  backend/src/main/resources/db/migration/V12__comments.sql   DB 테이블·컬럼 주석
  docs/erd/*.mmd                                              ERD 그림 원본 (컬럼 옆 설명)
  docs/erd/orbit-erd.html                                     ERD 페이지
  sql/V12__comments.md                                        SQL 문서

실행 (프로젝트 폴더에서):  python docs/erd/generate.py

주의: V12__comments.sql 은 한 번 DB 에 실행되면 고치면 안 돼요 (Flyway).
      설명을 바꾸고 싶으면 comments.txt 를 고친 뒤, 바뀐 부분만 V13__... 같은 새 파일로 추가하세요.
      ERD·문서만 다시 만들려면:  python docs/erd/generate.py --no-sql
"""
import html
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
ERD = ROOT / "docs" / "erd"
MIGRATION = ROOT / "backend" / "src" / "main" / "resources" / "db" / "migration"


def parse_comments():
    tables, columns, defaults, order = {}, {}, {}, []
    current = None
    for raw in (ERD / "comments.txt").read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("@"):
            name, _, desc = line[1:].partition(" ")
            current = name
            if name != "default":
                tables[name] = desc.strip()
                order.append(name)
                columns[name] = {}
            continue
        col, _, desc = line.partition(" ")
        (defaults if current == "default" else columns[current])[col] = desc.strip()
    return tables, columns, defaults, order


def migration_columns():
    """V2~ SQL 에서 테이블별 컬럼 목록을 읽어요 (DB 없이, V12 주석 파일은 빼고)."""
    result = {}
    files = sorted((f for f in MIGRATION.glob("V*__*.sql") if not f.name.startswith("V12__")),
                   key=lambda f: int(re.match(r"V(\d+)__", f.name).group(1)))
    for f in files:
        sql = f.read_text(encoding="utf-8")
        for m in re.finditer(r"create table (\w+) \((.*?)\n\);", sql, re.S):
            cols = []
            for line in m.group(2).splitlines():
                w = line.strip().split()
                if w and w[0] not in ("primary", "unique", "check", "constraint", "foreign", "or", "--") \
                        and not w[0].startswith(("(", "--")) and re.match(r"^[a-z_]+$", w[0]):
                    cols.append(w[0])
            result[m.group(1)] = cols
        # V13 부터: alter table ... add column 으로 늘어난 컬럼도 읽어요
        no_comments = re.sub(r"--[^\n]*", "", sql)
        for m in re.finditer(r"alter table (\w+)(.*?);", no_comments, re.S):
            for col in re.findall(r"add column (\w+)", m.group(2)):
                if col not in result.setdefault(m.group(1), []):
                    result[m.group(1)].append(col)
            for col in re.findall(r"drop column (\w+)", m.group(2)):
                if col in result.get(m.group(1), []):
                    result[m.group(1)].remove(col)
    return result


def comment_for(table, col, columns, defaults):
    return columns.get(table, {}).get(col) or defaults.get(col)


def write_sql(tables, columns, defaults, order, schema):
    q = lambda s: s.replace("'", "''")
    out = [
        "-- 테이블·컬럼 주석 (DBeaver 등에서 컬럼 설명으로 보여요)",
        "-- docs/erd/comments.txt 에서 자동으로 만든 파일이에요. 이 파일은 고치지 말고,",
        "-- 설명을 바꾸려면 comments.txt 를 고친 뒤 바뀐 부분만 새 V 파일로 추가하세요.",
        "",
    ]
    for t in order:
        out.append(f"comment on table {t} is '{q(tables[t])}';")
        for c in schema[t]:
            out.append(f"comment on column {t}.{c} is '{q(comment_for(t, c, columns, defaults))}';")
        out.append("")
    (MIGRATION / "V12__comments.sql").write_text("\n".join(out), encoding="utf-8")


ATTR = re.compile(r'^(\s+)(\w+) (\w+)((?: (?:PK|FK|UK),?)*)(?: "[^"]*")?\s*$')


def update_mmd(columns, defaults):
    for f in sorted(ERD.glob("*.mmd")):
        lines = f.read_text(encoding="utf-8").splitlines()
        out, table = [], None
        for line in lines:
            m_open = re.match(r"^\s+(\w+) \{\s*$", line)
            if m_open:
                table = m_open.group(1)
            elif line.strip() == "}":
                table = None
            elif table:
                m = ATTR.match(line)
                if m:
                    indent, typ, col, keys = m.groups()
                    c = comment_for(table, col, columns, defaults)
                    if c:
                        c = c.replace('"', "'")
                        line = f'{indent}{typ} {col}{keys} "{c}"'
            out.append(line)
        f.write_text("\n".join(out) + "\n", encoding="utf-8")


SECTIONS = [
    ("00-overview", "overview", "전체 지도", "users와 teams가 중심이고, 영역들은 대부분 팀에 붙어요. 점선은 영역끼리 이어지는 곳이에요."),
    ("01-member-team", "member", "① 회원·팀", "1단계. 회원가입·소셜 로그인, 템플릿으로 팀 만들기, 팀 가입 주소, 리더·팀원 권한."),
    ("02-task", "task", "② 할 일 보드", "1~2단계. 스프린트 칸반. 템플릿마다 열이 달라서 열도 테이블로 둬요. 카드 번호는 팀 안에서 #1부터 매겨요."),
    ("03-chat-vote", "chat", "③ 채팅·투표", "2단계. 팀 채팅, 회의 중 채팅, 편집기 옆 채팅을 방으로 나눠요. chat_read_status는 안 읽은 대화 요약에 써요."),
    ("04-cloud", "cloud", "④ 팀 클라우드", "2단계. 폴더, 버전 기록, 파일 댓글, 휴지통(30일). 파일 내용은 DB(file_blobs)에 1MB 조각으로 저장해요."),
    ("05-notification", "noti", "⑤ 알림·모바일", "3~4단계. 알림 센터, 종류·채널별 설정, 푸시 토큰, 마감 알림 중복 발송 방지."),
    ("06-github-code", "github", "⑥ GitHub·실시간 코딩", "4단계. 저장소 연결, 커밋의 #번호로 카드 연결, 공동 작성자, 실시간 코딩의 파일·브랜치·동시 편집 변경."),
    ("07-meeting", "meeting", "⑦ 회의실", "4단계. 회의 일정·참가 기록·녹음, 녹음을 AI가 정리한 회의록."),
    ("08-ai-activity", "ai", "⑧ AI·기여도", "3~4단계. AI는 다른 영역의 데이터를 읽기만 하고 결과만 여기에 저장해요. activity_logs가 기여도 그래프의 재료예요."),
    ("09-calendar", "calendar", "⑨ 캘린더", "마감·회의는 각 테이블에서 바로 가져오고, 여기에는 직접 만든 일정(MT, 발표 연습 등)만 저장해요."),
    ("10-market", "market", "⑩ 외주·마켓 (2단계)", "핵심 플랫폼을 완성한 뒤 붙여요. 결제·정산 테이블은 PG사를 정한 뒤 다시 맞춰야 해요."),
]


def build_html(tables):
    total, toc, body = 0, [], []
    for f, sid, title, desc in SECTIONS:
        src = (ERD / f"{f}.mmd").read_text(encoding="utf-8")
        own = re.findall(r"^\s+(\w+) \{\s*$", src, re.M)  # 이 영역의 테이블 (id 만 있는 다른 영역 상자 제외)
        total += len(own)
        count = f"{len(own)}개" if own else ""
        toc.append(f'<a href="#{sid}"><span>{html.escape(title)}</span><span>{count}</span></a>')
        rows = "".join(
            f"<tr><td><code>{t}</code></td><td>{html.escape(tables.get(t, ''))}</td></tr>" for t in own)
        legend = f'<table class="tables"><thead><tr><th>테이블</th><th>설명</th></tr></thead><tbody>{rows}</tbody></table>' if own else ""
        body.append(
            f'<section id="{sid}"><h2>{html.escape(title)}'
            + (f' <span class="n">{len(own)} tables</span>' if own else "")
            + f'</h2><p>{html.escape(desc)}</p>{legend}'
            f'<div class="panel"><pre class="mermaid">{html.escape(src)}</pre></div></section>'
        )
    page = (ERD / "template.html").read_text(encoding="utf-8")
    page = page.replace("__TOTAL__", str(total)).replace("__TOC__", "\n    ".join(toc)).replace("__SECTIONS__", "\n    ".join(body))
    (ERD / "orbit-erd.html").write_text(page, encoding="utf-8")
    return total


def write_sql_md(order):
    sql = (MIGRATION / "V12__comments.sql").read_text(encoding="utf-8").rstrip()
    md = (
        "# V12 테이블·컬럼 주석\n\n"
        "원본: `backend/src/main/resources/db/migration/V12__comments.sql`\n\n"
        f"테이블 {len(order)}개와 모든 컬럼에 한글 설명을 달아요. 설명 원본은 `docs/erd/comments.txt` 예요.\n\n"
        "```sql\n" + sql + "\n```\n"
    )
    (ROOT / "sql" / "V12__comments.md").write_text(md, encoding="utf-8")
    readme = ROOT / "sql" / "README.md"
    if readme.exists():
        text = readme.read_text(encoding="utf-8")
        row = "| [V12](V12__comments.md) | 테이블·컬럼 주석 | 모든 테이블 (DBeaver 에서 컬럼 설명으로 보여요) |"
        if "V12__comments.md" not in text:
            text = re.sub(r"(\| \[V11\][^\n]*\n)", r"\1" + row + "\n", text)
            readme.write_text(text, encoding="utf-8")


def main():
    tables, columns, defaults, order = parse_comments()
    schema = migration_columns()

    missing_tables = sorted(set(schema) - set(tables))
    missing_cols = [f"{t}.{c}" for t in schema for c in schema[t] if not comment_for(t, c, columns, defaults)]
    unknown_cols = [f"{t}.{c}" for t in columns for c in columns[t] if c not in schema.get(t, [])]
    if missing_tables or missing_cols or unknown_cols:
        print("설명이 없는 테이블:", missing_tables)
        print("설명이 없는 컬럼:", missing_cols)
        print("DB 에 없는 컬럼 설명 (오타?):", unknown_cols)
        sys.exit(1)

    if "--no-sql" not in sys.argv:
        write_sql(tables, columns, defaults, order, schema)
        write_sql_md(order)
    update_mmd(columns, defaults)
    total = build_html(tables)
    n_cols = sum(len(v) for v in schema.values())
    print(f"테이블 {len(schema)}개, 컬럼 {n_cols}개 주석 완료 / ERD 테이블 {total}개")


if __name__ == "__main__":
    main()
