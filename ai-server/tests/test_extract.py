"""글자 꺼내기: 지퍼 폭탄 거절, 한도에서 일찍 멈추기, 이상한 파일.
실행: ai-server 폴더에서  python -m pytest -q
"""
import io
import struct
import zipfile
import zlib

import openpyxl
import pptx
import pytest
from pptx.util import Inches
from pypdf import PdfReader, PdfWriter

from app import extract


def _zip(entries: dict[str, bytes]) -> bytes:
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for name, data in entries.items():
            z.writestr(name, data)
    return out.getvalue()


def _saved(doc) -> bytes:
    out = io.BytesIO()
    doc.save(out)
    return out.getvalue()


def _deck(slides: int, text: str) -> bytes:
    prs = pptx.Presentation()
    for _ in range(slides):
        slide = prs.slides.add_slide(prs.slide_layouts[6])
        slide.shapes.add_textbox(0, 0, Inches(5), Inches(1)).text_frame.text = text
    return _saved(prs)


@pytest.mark.parametrize("name", ["a.docx", "a.pptx", "a.xlsx"])
def test_항목이_너무_많은_ZIP_은_거절(name):
    data = _zip({f"{i}.xml": b"" for i in range(extract.MAX_ZIP_ENTRIES + 1)})
    with pytest.raises(extract.Unsupported, match="너무 크거나 깨져서"):
        extract.extract(name, data)


def test_풀었을_때_너무_큰_ZIP_은_거절(monkeypatch):
    # 실제로 수백 MB 를 만들지 않도록 상한을 줄여서 확인해요
    monkeypatch.setattr(extract, "MAX_ZIP_TOTAL", 1000)
    monkeypatch.setattr(extract, "MAX_ZIP_ENTRY", 800)
    for entries in ({"a": b"0" * 600, "b": b"0" * 600}, {"a": b"0" * 900}):
        with pytest.raises(extract.Unsupported, match="너무 크거나 깨져서"):
            extract.extract("a.docx", _zip(entries))


def test_ZIP_이_아니면_거절():
    with pytest.raises(extract.Unsupported, match="너무 크거나 깨져서"):
        extract.extract("a.pptx", b"<html>not a zip</html>")


def test_긴_pptx_는_한도에서_멈춘다(monkeypatch):
    monkeypatch.setattr(extract, "MAX_CHARS", 1000)
    read = []
    original = extract._slide_texts
    monkeypatch.setattr(extract, "_slide_texts", lambda slide: read.append(1) or original(slide))

    result = extract.extract("a.pptx", _deck(30, "가" * 300))

    assert result.truncated and len(result.text) == 1000
    assert len(read) == 4  # 300자씩이라 4번째 슬라이드에서 넘고, 뒤는 읽지 않아요


def test_노트_칸이_없는_슬라이드():
    prs = pptx.Presentation(io.BytesIO(_deck(1, "노트 칸이 지워진 슬라이드의 본문입니다 " * 2)))
    notes = prs.slides[0].notes_slide
    for shape in list(notes.placeholders):
        shape._element.getparent().remove(shape._element)
    assert notes.notes_text_frame is None

    assert "본문입니다" in extract.extract("a.pptx", _saved(prs)).text


def test_xlsx_는_열과_칸_글자_수를_제한한다():
    wb = openpyxl.Workbook()
    ws = wb.active
    ws.append([f"열{c}" for c in range(1, 61)])
    ws.append(["긴" * 900])

    text = extract.extract("a.xlsx", _saved(wb)).text

    assert "열50" in text and "열51" not in text
    assert "긴" * 500 in text and "긴" * 501 not in text


@pytest.mark.parametrize("change", ["줄", "칸", "글자", "시트"])
def test_xlsx_에서_뺀_내용이_있으면_앞부분만_읽었다고_알린다(change):
    wb = openpyxl.Workbook()
    ws = wb.active
    for r in range(50):
        ws.append([f"{r}번째 줄의 내용"] + [""] * 49)
    assert not extract.extract("a.xlsx", _saved(wb)).truncated  # 딱 상한까지는 다 읽은 거예요

    if change == "줄":
        ws.append(["51번째"])
    elif change == "칸":
        ws.cell(3, 51, "넘침")
    elif change == "글자":
        ws.cell(3, 2, "긴" * 501)
    else:
        for _ in range(5):
            wb.create_sheet()
    assert extract.extract("a.xlsx", _saved(wb)).truncated


def test_공백을_줄여_한도_안에_들어와도_앞부분만_읽은_것은_알린다(monkeypatch):
    monkeypatch.setattr(extract, "MAX_CHARS", 1000)
    result = extract.extract("a.pptx", _deck(30, "가" * 100 + "\n" * 200 + "나" * 100))
    assert result.truncated and len(result.text) < 1000


def test_pdf_는_쪽_수_상한까지만_읽는다(monkeypatch):
    monkeypatch.setattr(extract, "MAX_PDF_PAGES", 3)
    writer = PdfWriter()
    for _ in range(10):
        writer.add_blank_page(width=200, height=200)
    out = io.BytesIO()
    writer.write(out)
    read = []
    from pypdf._page import PageObject
    monkeypatch.setattr(PageObject, "extract_text", lambda self, *a, **k: read.append(1) or "")

    result = extract.extract("a.pdf", out.getvalue())

    assert len(read) == 3
    assert result.truncated and len(PdfReader(io.BytesIO(result.pdf_bytes)).pages) == extract.SCANNED_PAGES


def test_스캔본이_너무_크면_쪽_수를_줄인다(monkeypatch):
    def pdf(pages):
        writer = PdfWriter()
        for _ in range(pages):
            writer.add_blank_page(width=200, height=200)
        out = io.BytesIO()
        writer.write(out)
        return out.getvalue()

    data = pdf(8)
    two = len(extract.extract("a.pdf", pdf(2)).pdf_bytes)
    monkeypatch.setattr(extract, "MAX_SCAN_BYTES", two)
    result = extract.extract("a.pdf", data)
    assert len(PdfReader(io.BytesIO(result.pdf_bytes)).pages) == 2 and result.truncated

    monkeypatch.setattr(extract, "MAX_SCAN_BYTES", 10)
    with pytest.raises(extract.Unsupported, match="스캔본이 너무 커서"):
        extract.extract("a.pdf", data)


def test_암호_PDF_를_풀_도구가_없으면_Unsupported(monkeypatch):
    from pypdf.errors import DependencyError

    def fail(self, *a, **k):
        raise DependencyError("cryptography is required")

    monkeypatch.setattr(PdfReader, "__init__", fail)
    with pytest.raises(extract.Unsupported, match="암호가 걸린"):
        extract.extract("a.pdf", b"%PDF-1.7")


def _section(*body: str) -> bytes:
    return ('<?xml version="1.0" encoding="UTF-8"?>'
            '<hs:sec xmlns:hs="http://www.hancom.co.kr/hwpml/2011/section" '
            'xmlns:hp="http://www.hancom.co.kr/hwpml/2011/paragraph">' + "".join(body) + "</hs:sec>").encode()


def _p(*texts: str) -> str:
    return "<hp:p>" + "".join(f"<hp:run><hp:t>{t}</hp:t></hp:run>" for t in texts) + "</hp:p>"


def _hwpx(*sections: bytes) -> bytes:
    entries = {"mimetype": b"application/hwp+zip"}
    entries.update({f"Contents/section{i}.xml": s for i, s in enumerate(sections)})
    # ZIP 안의 순서와 상관없이 번호 순서로 읽어야 해요
    return _zip(dict(reversed(list(entries.items()))))


def test_hwpx_는_구역_번호_순서대로_문단마다_한_줄():
    table = ("<hp:p><hp:run><hp:t>표 앞 글</hp:t><hp:tbl><hp:tr><hp:tc><hp:subList>"
             + _p("첫째 칸") + _p("둘째 칸") + "</hp:subList></hp:tc></hp:tr></hp:tbl></hp:run></hp:p>")
    sections = [_section(_p("발표 계획서 ", "초안"), table)]
    sections += [_section(_p(f"{i}번 구역의 문단")) for i in range(1, 11)]

    text = extract.extract("a.hwpx", _hwpx(*sections)).text

    assert text.splitlines()[:4] == ["발표 계획서 초안", "표 앞 글", "첫째 칸", "둘째 칸"]
    assert text.splitlines()[4:] == [f"{i}번 구역의 문단" for i in range(1, 11)]  # 2 다음에 10 이 아니라 번호순


def test_긴_hwpx_는_한도에서_멈춘다(monkeypatch):
    monkeypatch.setattr(extract, "MAX_CHARS", 1000)
    # 두 번째 구역은 깨져 있어요. 한도에서 멈추면 거기까지 가지 않아요
    result = extract.extract("a.hwpx", _hwpx(_section(*[_p("가" * 300)] * 10), b"<broken"))

    assert result.truncated and len(result.text) == 1000


def test_hwpx_글_안의_탭과_줄바꿈_태그_뒤_글자도_읽는다():
    p = "<hp:p><hp:run><hp:t>앞<hp:tab/>가운데<hp:lineBreak/>뒤</hp:t></hp:run><hp:run><hp:t> 이어지는 글이 조금 더</hp:t></hp:run></hp:p>"
    assert extract.extract("a.hwpx", _hwpx(_section(p, _p("다음 문단의 글이에요")))).text.splitlines() == [
        "앞가운데뒤 이어지는 글이 조금 더", "다음 문단의 글이에요"]


def test_큰_글_파일은_정리하기_전에_자르고_공백이_길어도_금방_끝난다(monkeypatch):
    seen = []
    tidy = extract._tidy
    monkeypatch.setattr(extract, "_tidy", lambda t: seen.append(len(t)) or tidy(t))

    result = extract.extract("a.txt", ("글" * 100 + " " * 5_000_000 + "끝").encode())

    assert seen == [extract.MAX_CHARS * extract.RAW_FACTOR]
    assert result.truncated and result.text == "글" * 100


@pytest.mark.parametrize("data", [
    _zip({"mimetype": b"application/hwp+zip"}),
    _hwpx(b"<broken"),
    _hwpx(b'<!DOCTYPE a [<!ENTITY x "y">]><a><p><t>&x;</t></p></a>'),
])
def test_읽을_수_없는_hwpx(data):
    with pytest.raises(extract.Unsupported, match="한글 파일을 읽지 못했어요"):
        extract.extract("a.hwpx", data)


def test_코드와_설정_파일은_요약하지_않는다():
    for name in ("Main.java", "app.js", "a.json", "a.yml", "a.log", "a.css", "a.sh", "a.sql", "a.html", "a.hwp"):
        assert not extract.is_supported(name), name
    for name in ("a.pdf", "a.docx", "a.pptx", "a.xlsx", "a.HWPX", "a.txt", "a.md", "a.csv", "a.tsv"):
        assert extract.is_supported(name), name


def test_예상_못_한_오류도_Unsupported(monkeypatch):
    def boom(data):
        raise RuntimeError("x")

    monkeypatch.setattr(extract, "_decode", boom)
    with pytest.raises(extract.Unsupported, match=r"파일을 읽지 못했어요 \(RuntimeError\)"):
        extract.extract("a.txt", b"abc")


# ── 지퍼 폭탄: 목록에 적힌 크기를 믿지 않아요 ──────────────────

def _forged(declared: int, real: int = 4 * 1024 * 1024, forge_crc: bool = True) -> bytes:
    """real 바이트로 풀리는 항목의 목록(중앙·로컬 헤더) 크기를 declared 로 속인 ZIP.
    forge_crc 면 CRC 도 앞 declared 바이트의 값으로 맞춰서 zipfile 이 오류를 내지 않게 해요"""
    data = bytearray(_zip({"word/document.xml": b"\0" * real}))
    crc = zlib.crc32(b"\0" * declared) if forge_crc else struct.unpack("<I", data[14:18])[0]
    central = data.rindex(b"PK\x01\x02")
    struct.pack_into("<I", data, central + 16, crc)
    struct.pack_into("<I", data, central + 24, declared)
    struct.pack_into("<I", data, 14, crc)
    struct.pack_into("<I", data, 22, declared)
    return bytes(data)


def test_적힌_크기보다_크게_풀리는_ZIP_은_CRC_를_속여도_거절():
    forged = _forged(100)
    # zipfile 은 적힌 크기에서 잘라 버려서 오류 없이 100바이트만 읽혀요 (이게 속임수가 통하는 이유)
    with zipfile.ZipFile(io.BytesIO(forged)) as z:
        assert len(z.read("word/document.xml")) == 100
    with pytest.raises(extract.Unsupported, match="너무 크거나 깨져서"):
        extract.extract("a.docx", forged)


def test_적힌_크기가_실제와_다르면_작게_속인_것도_거절():
    with pytest.raises(extract.Unsupported, match="너무 크거나 깨져서"):
        extract.extract("a.docx", _forged(100, real=300, forge_crc=True))


def test_압축_크기가_데이터_밖이면_거절():
    data = bytearray(_zip({"a.xml": b"hello world " * 20}))
    central = data.rindex(b"PK\x01\x02")
    struct.pack_into("<I", data, central + 20, 10_000_000)
    with pytest.raises(extract.Unsupported, match="너무 크거나 깨져서"):
        extract.extract("a.docx", bytes(data))


def test_STORED_와_DEFLATED_밖의_방식은_거절():
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_BZIP2) as z:
        z.writestr("a.xml", b"hello world " * 20)
    with pytest.raises(extract.Unsupported, match="너무 크거나 깨져서"):
        extract.extract("a.docx", out.getvalue())


def test_STORED_항목은_크기가_같아야_통과():
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_STORED) as z:
        z.writestr("a.xml", b"hello world " * 20)
    extract._check_zip(out.getvalue())


def test_정상_ZIP_은_통과():
    extract._check_zip(_zip({"a.xml": b"hello world " * 5000, "b.xml": b"x"}))


def test_압축함으로_적힌_빈_폴더_항목은_통과():
    """크기 0 · 압축 크기 0 인데 방식만 DEFLATED 인 항목 (풀 것이 없어서 정상이에요)"""
    data = bytearray(_zip({"word/": b""}))
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        info = z.infolist()[0]
    start = 30 + len("word/")
    del data[start:start + info.compress_size]  # 압축 바이트를 없애고 크기·위치를 맞춰요
    central, end = data.rindex(b"PK"), data.rindex(b"PK")
    struct.pack_into("<H", data, central + 10, zipfile.ZIP_DEFLATED)
    struct.pack_into("<I", data, central + 20, 0)
    struct.pack_into("<I", data, end + 16, central)
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        assert z.infolist()[0].compress_size == 0
    extract._check_zip(bytes(data))
