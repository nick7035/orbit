"""파일에서 글자 꺼내기. 자료 요약에서 쓰고, 나중에 자료 기반 Q&A(RAG)에서도 같은 코드를 다시 써요.

지원: 글 파일(txt·md·csv·tsv), PDF, Word(docx), PowerPoint(pptx), Excel(xlsx), 한글(hwpx)
그 밖의 형식(코드·설정·로그·이미지·영상·음성·압축·옛 hwp/doc/ppt/xls)은 Unsupported 로 알려 줘요.
확장자 목록은 backend 의 FileAiReader.SUMMARY_EXT 와 같아야 해요.
"""
import io
import re
import struct
import zipfile
import zlib
from dataclasses import dataclass

# Claude 에 넣는 글자 수 상한. 넘으면 앞부분만 써요 (비용·속도 절약)
MAX_CHARS = 40_000
# 빈 줄·공백을 줄이기 전에 읽는 글자 수 (MAX_CHARS 의 몇 배)
RAW_FACTOR = 5
# 글자가 거의 없는 PDF(스캔본)는 앞쪽 이만큼의 쪽만 PDF 그대로 보내요
SCANNED_PAGES = 5
# 스캔본으로 보내는 PDF 크기 상한 (base64 로 바꾸면 4/3 배. API 요청은 32MB 까지예요)
MAX_SCAN_BYTES = 20 * 1024 * 1024
# 이 글자 수보다 적으면 스캔본으로 봐요 (쪽마다 평균)
SCANNED_CHARS_PER_PAGE = 30
# 글자를 뽑아 보는 PDF 쪽 수 상한 (빈 쪽 수천 장짜리에 시간을 쓰지 않게)
MAX_PDF_PAGES = 500
# docx·pptx·xlsx·hwpx(ZIP) 를 열기 전에 확인하는 상한: 항목 수, 풀었을 때 합계, 한 항목 크기
MAX_ZIP_ENTRIES = 5000
MAX_ZIP_TOTAL = 200 * 1024 * 1024
MAX_ZIP_ENTRY = 100 * 1024 * 1024
# Excel 에서 읽는 줄·칸·칸 글자 수 상한
MAX_XLSX_SHEETS = 5
MAX_XLSX_ROWS = 50
MAX_XLSX_COLS = 50
MAX_CELL_CHARS = 500

TEXT_EXT = {"txt", "md", "csv", "tsv"}
OFFICE_EXT = {"pdf", "docx", "pptx", "xlsx", "hwpx"}


class Unsupported(Exception):
    """요약하지 않는 파일. message 는 화면에 그대로 보여 줘요"""

    def __init__(self, message: str):
        super().__init__(message)
        self.message = message


@dataclass
class Extracted:
    text: str
    truncated: bool
    # 스캔본 PDF 라 글자 대신 PDF(앞쪽 몇 쪽)를 그대로 보낼 때만 있어요
    pdf_bytes: bytes | None = None


def ext_of(name: str) -> str:
    dot = name.rfind(".")
    return name[dot + 1:].lower() if dot >= 0 else ""


def is_supported(name: str) -> bool:
    e = ext_of(name)
    return e in TEXT_EXT or e in OFFICE_EXT


def extract(name: str, data: bytes) -> Extracted:
    try:
        return _extract(name, data)
    except Unsupported:
        raise
    except Exception as e:  # 이상한 파일 때문에 500 이 나지 않게
        raise Unsupported(f"파일을 읽지 못했어요 ({type(e).__name__})")


def _extract(name: str, data: bytes) -> Extracted:
    e = ext_of(name)
    if e in TEXT_EXT:
        return _finish(_decode(data))
    if e == "pdf":
        return _pdf(data)
    if e in ("docx", "pptx", "xlsx", "hwpx"):
        _check_zip(data)
    if e == "hwpx":
        return _finish(*_hwpx(data))
    if e == "docx":
        return _finish(*_docx(data))
    if e == "pptx":
        return _finish(*_pptx(data))
    if e == "xlsx":
        return _finish(*_xlsx(data))
    raise Unsupported("이 형식은 요약하지 않아요")


def _check_zip(data: bytes) -> None:
    """압축을 풀기 전에 목록의 크기를 보고, 적힌 크기보다 크게 풀리는 항목(지퍼 폭탄)을 걸러요.
    목록의 크기는 거짓말일 수 있어서 항목마다 원본 압축 바이트를 직접 풀어 크기만 세요 (결과는 버려요)"""
    broken = "파일 구조가 너무 크거나 깨져서 요약하지 않았어요"
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            infos = z.infolist()
            sizes = [i.file_size for i in infos]
        if (len(sizes) > MAX_ZIP_ENTRIES or sum(sizes) > MAX_ZIP_TOTAL
                or max(sizes, default=0) > MAX_ZIP_ENTRY):
            raise Unsupported(broken)
        view = memoryview(data)
        for info in infos:
            if not _entry_size_matches(view, info):
                raise Unsupported(broken)
    except (zipfile.BadZipFile, zlib.error, struct.error):
        raise Unsupported(broken)


def _entry_size_matches(view: memoryview, info: zipfile.ZipInfo) -> bool:
    """항목을 실제로 풀었을 때 크기가 목록에 적힌 file_size 와 같은지"""
    if info.flag_bits & 0x1:  # 암호 항목은 파서가 암호 오류를 내며 풀지 않아요
        return True
    if info.compress_type not in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED):
        return False
    start = info.header_offset
    if start < 0 or start + 30 > len(view):
        return False
    signature, = struct.unpack("<I", view[start:start + 4])
    if signature != 0x04034B50:
        return False
    name_len, extra_len = struct.unpack("<HH", view[start + 26:start + 30])
    begin = start + 30 + name_len + extra_len
    end = begin + info.compress_size
    if end > len(view):
        return False
    raw = view[begin:end]
    if info.compress_type == zipfile.ZIP_STORED:
        return info.compress_size == info.file_size
    if info.compress_size == 0:  # 폴더 같은 빈 항목을 '압축함'으로 적는 프로그램도 있어요 (풀 것이 없어요)
        return info.file_size == 0

    chunk_size = 65536
    inflater = zlib.decompressobj(-15)
    total = 0
    for pos in range(0, len(raw), chunk_size):
        pending = raw[pos:pos + chunk_size]
        while True:
            out = inflater.decompress(pending, chunk_size)
            total += len(out)
            if total > info.file_size:
                return False
            pending = inflater.unconsumed_tail
            if inflater.eof or (not pending and len(out) < chunk_size):
                break
        if inflater.eof:
            break
    return inflater.eof and total == info.file_size


def _finish(text: str, cut: bool = False) -> Extracted:
    """cut: 꺼낼 때 이미 뒤를 읽지 않고 멈췄는지"""
    # 정리하기 전에 먼저 잘라요. 수십 MB 글 파일을 통째로 다듬느라 서버가 멈추지 않게
    cut = cut or len(text) > MAX_CHARS * RAW_FACTOR
    text = _tidy(text[:MAX_CHARS * RAW_FACTOR])
    if len(text) < 20:
        raise Unsupported("글자가 거의 없어서 요약하지 않았어요")
    if len(text) > MAX_CHARS:
        return Extracted(text[:MAX_CHARS], truncated=True)
    return Extracted(text, truncated=cut)


def _tidy(text: str) -> str:
    """빈 줄과 공백을 줄여서 같은 글자 수에 내용이 더 많이 들어가게 해요"""
    text = text.replace("\r\n", "\n").replace("\x00", "")
    text = "\n".join(line.rstrip(" \t") for line in text.split("\n"))
    text = re.sub(r"\n{3,}", "\n\n", text)
    return text.strip()


def _decode(data: bytes) -> str:
    # 한국 윈도우에서 만든 글 파일은 CP949(EUC-KR) 인 경우가 많아요
    for enc in ("utf-8-sig", "cp949"):
        try:
            return data.decode(enc)
        except UnicodeDecodeError:
            continue
    raise Unsupported("글자 인코딩을 알 수 없어서 요약하지 않았어요")


def _pdf(data: bytes) -> Extracted:
    from pypdf import PdfReader, PdfWriter
    from pypdf.errors import DependencyError, PdfReadError

    try:
        reader = PdfReader(io.BytesIO(data))
        if reader.is_encrypted and not reader.decrypt(""):
            raise Unsupported("암호가 걸린 PDF 라 요약하지 않았어요")
        pages = reader.pages
        parts: list[str] = []
        total = 0
        for i, page in enumerate(pages[:MAX_PDF_PAGES]):
            t = page.extract_text() or ""
            parts.append(f"[{i + 1}쪽]\n{t}")
            total += len(t)
            if total > MAX_CHARS:
                break
    except Unsupported:
        raise
    except DependencyError:  # AES 암호 PDF 는 cryptography 가 있어야 열 수 있어요
        raise Unsupported("암호가 걸린 PDF 라 요약하지 않았어요")
    except (PdfReadError, ValueError, KeyError, TypeError) as e:
        raise Unsupported(f"PDF 를 읽지 못했어요 ({type(e).__name__})")

    page_count = len(pages)
    if page_count and total < SCANNED_CHARS_PER_PAGE * min(page_count, SCANNED_PAGES):
        # 글자가 거의 없으면 스캔본이에요. 앞쪽 몇 쪽만 PDF 로 보내 Claude 가 그림으로 읽게 해요
        # 그림이 커서 상한을 넘으면 쪽 수를 줄여서 다시 만들어요
        for count in range(min(SCANNED_PAGES, page_count), 0, -1):
            writer = PdfWriter()
            for page in pages[:count]:
                writer.add_page(page)
            out = io.BytesIO()
            writer.write(out)
            if out.tell() <= MAX_SCAN_BYTES:
                return Extracted(text="", truncated=page_count > count, pdf_bytes=out.getvalue())
        raise Unsupported("스캔본이 너무 커서 요약하지 않았어요")

    result = _finish("\n\n".join(parts))
    if len(parts) < page_count:
        result.truncated = True
    return result


def _docx(data: bytes) -> tuple[str, bool]:
    import docx

    try:
        d = docx.Document(io.BytesIO(data))
    except Exception as e:  # python-docx 는 깨진 파일에 여러 종류의 오류를 내요
        raise Unsupported(f"Word 파일을 읽지 못했어요 ({type(e).__name__})")
    lines: list[str] = []
    total = 0
    for p in d.paragraphs:
        t = p.text
        if t.strip():
            lines.append(t)
            total += len(t) + 1
            if total > MAX_CHARS:
                return "\n".join(lines), True
    for table in d.tables:
        for row in table.rows:
            cells = [c.text.strip() for c in row.cells]
            if any(cells):
                lines.append(" | ".join(cells))
                total += len(lines[-1]) + 1
                if total > MAX_CHARS:
                    return "\n".join(lines), True
    return "\n".join(lines), False


def _pptx(data: bytes) -> tuple[str, bool]:
    from pptx import Presentation

    try:
        prs = Presentation(io.BytesIO(data))
    except Exception as e:
        raise Unsupported(f"PowerPoint 파일을 읽지 못했어요 ({type(e).__name__})")
    out: list[str] = []
    total = 0
    for i, slide in enumerate(prs.slides, start=1):
        texts: list[str] = []
        for text in _slide_texts(slide):
            texts.append(text)
            total += len(text) + 1
            if total > MAX_CHARS:
                break
        if texts:
            out.append(f"[슬라이드 {i}]\n" + "\n".join(texts))
        if total > MAX_CHARS:
            break
    return "\n\n".join(out), total > MAX_CHARS


def _slide_texts(slide):
    """슬라이드의 글: 글상자, 표(줄마다), 발표자 노트 순서"""
    for shape in slide.shapes:
        if shape.has_text_frame and shape.text_frame.text.strip():
            yield shape.text_frame.text.strip()
        elif getattr(shape, "has_table", False) and shape.has_table:
            for row in shape.table.rows:
                yield " | ".join(c.text.strip() for c in row.cells)
    # 노트 칸이 없는 노트 슬라이드도 있어요
    frame = slide.notes_slide.notes_text_frame if slide.has_notes_slide else None
    if frame is not None and frame.text.strip():
        yield "(발표자 노트) " + frame.text.strip()


def _hwpx(data: bytes) -> tuple[str, bool]:
    """한글 hwpx(ZIP): Contents/section0.xml, section1.xml … 을 번호 순서로 읽어 문단마다 한 줄. 표 안 글도 같아요"""
    from defusedxml import ElementTree

    broken = "한글 파일을 읽지 못했어요"
    paragraphs: list[list[str]] = []
    total = 0
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            found = (re.fullmatch(r"Contents/section(\d+)\.xml", n) for n in z.namelist())
            sections = sorted((m for m in found if m), key=lambda m: int(m.group(1)))
            if not sections:
                raise Unsupported(broken)
            for section in sections:
                with z.open(section.group(0)) as xml:
                    for text in _hwpx_texts(ElementTree.iterparse(xml, events=("start", "end")), paragraphs):
                        total += len(text) + 1
                        if total > MAX_CHARS:
                            break
                if total > MAX_CHARS:
                    break
    except Unsupported:
        raise
    except Exception:  # 깨진 ZIP·XML, 암호 걸린 문서
        raise Unsupported(broken)
    lines = ("".join(p) for p in paragraphs)
    return "\n".join(line for line in lines if line.strip()), total > MAX_CHARS


def _hwpx_texts(events, paragraphs: list[list[str]]):
    """구역 XML 을 흘려 읽으며 글 조각을 문단에 담고 하나씩 돌려줘요. 다 읽은 태그는 바로 버려서 큰 문서도 메모리를 적게 써요.
    표가 문단 안에 들어 있어서, 안쪽 문단은 따로 한 줄이 돼요 (네임스페이스는 무시)"""
    parents = []  # 지금 열려 있는 태그
    opened: list[list[str]] = []  # 지금 열려 있는 문단
    text_node = None  # 지금 열려 있는 글 태그. 안쪽 태그의 뒤 글자까지 모아야 해서 닫힐 때까지 버리지 않아요
    for event, node in events:
        local = node.tag.rsplit("}", 1)[-1]
        if event == "start":
            parents.append(node)
            if text_node is not None:
                continue
            if local == "p":
                opened.append([])
                paragraphs.append(opened[-1])
            elif local == "t" and opened:
                text_node = node
            continue
        parents.pop()
        if text_node is not None:
            if node is not text_node:
                continue
            text_node = None
            text = "".join(node.itertext())
            opened[-1].append(text)
            yield text
        elif local == "p":
            opened.pop()
        if parents:
            parents[-1].remove(node)


def _xlsx(data: bytes) -> tuple[str, bool]:
    from openpyxl import load_workbook

    try:
        wb = load_workbook(io.BytesIO(data), read_only=True, data_only=True)
    except Exception as e:
        raise Unsupported(f"Excel 파일을 읽지 못했어요 ({type(e).__name__})")
    out: list[str] = []
    total = 0
    try:
        cut = len(wb.worksheets) > MAX_XLSX_SHEETS
        for ws in wb.worksheets[:MAX_XLSX_SHEETS]:  # 앞쪽 시트 5개, 시트마다 50줄만
            rows = []
            # 상한보다 조금 더 읽어 봐서, 뺀 내용이 있는지 알아요 (빈 줄·칸만 남았으면 뺀 것이 아니에요)
            for i, row in enumerate(ws.iter_rows(max_row=MAX_XLSX_ROWS * 2, max_col=MAX_XLSX_COLS + 1, values_only=True)):
                values = ["" if v is None else str(v) for v in row]
                if i >= MAX_XLSX_ROWS:
                    if any(values):
                        cut = True
                        break
                    continue
                cut = cut or any(values[MAX_XLSX_COLS:]) or any(len(v) > MAX_CELL_CHARS for v in values)
                cells = [v[:MAX_CELL_CHARS] for v in values[:MAX_XLSX_COLS]]
                if any(cells):
                    rows.append("\t".join(cells).rstrip())
                    total += len(rows[-1]) + 1
                    if total > MAX_CHARS:
                        break
            if rows:
                out.append(f"[시트 {ws.title}]\n" + "\n".join(rows))
            if total > MAX_CHARS:
                break
    finally:
        wb.close()
    return "\n\n".join(out), cut or total > MAX_CHARS
