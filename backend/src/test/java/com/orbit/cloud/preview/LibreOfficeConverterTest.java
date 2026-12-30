package com.orbit.cloud.preview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** soffice 찾기 규칙 (LibreOffice 가 없어도 돌아가요) */
class LibreOfficeConverterTest {

    @TempDir
    Path dir;

    @Test
    void 설정한_경로가_있으면_그것을_쓴다() throws Exception {
        Path exe = Files.createFile(dir.resolve("my-soffice.exe"));

        assertThat(LibreOfficeConverter.find(exe.toString(), null, true)).isEqualTo(exe);
    }

    @Test
    void 설정한_경로가_없는_파일이면_찾지_않는다() {
        assertThat(LibreOfficeConverter.find(dir.resolve("없음.exe").toString(), dir.toString(), true)).isNull();
    }

    @Test
    void PATH에서_찾는다() throws Exception {
        Path bin = Files.createDirectories(dir.resolve("bin"));
        Path exe = Files.createFile(bin.resolve("soffice.exe"));
        String path = dir.resolve("없는폴더") + File.pathSeparator + bin;

        assertThat(LibreOfficeConverter.find("", path, true)).isEqualTo(exe);
    }

    @Test
    void 앞부분이_확장자와_맞으면_바꾼다() {
        byte[] zip = { 'P', 'K', 3, 4, 20, 0, 0, 0 };
        byte[] ole = { (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1 };
        byte[] rtf = "{\\rtf1\\a".getBytes(StandardCharsets.US_ASCII);

        for (String ext : new String[] { "pptx", "docx", "xlsx", "odp", "odt", "ods" }) {
            assertThat(LibreOfficeConverter.magicMatches(ext, zip)).as(ext).isTrue();
        }
        for (String ext : new String[] { "ppt", "doc", "xls" }) {
            assertThat(LibreOfficeConverter.magicMatches(ext, ole)).as(ext).isTrue();
        }
        assertThat(LibreOfficeConverter.magicMatches("rtf", rtf)).isTrue();
    }

    @Test
    void HTML_위장_빈_파일_짧은_파일은_거절한다() {
        byte[] html = "<html><b".getBytes(StandardCharsets.US_ASCII);

        assertThat(LibreOfficeConverter.magicMatches("docx", html)).isFalse();
        assertThat(LibreOfficeConverter.magicMatches("doc", html)).isFalse();
        assertThat(LibreOfficeConverter.magicMatches("rtf", html)).isFalse();
        assertThat(LibreOfficeConverter.magicMatches("docx", new byte[0])).isFalse();
        assertThat(LibreOfficeConverter.magicMatches("docx", new byte[] { 'P', 'K' })).isFalse();
        assertThat(LibreOfficeConverter.magicMatches("bin", html)).isFalse();
    }

    @Test
    void 내용이_다르면_soffice를_실행하지_않는다() throws Exception {
        // 실행할 수 없는 가짜 soffice: 실행하려 했다면 다른 오류 문구가 나와요
        var c = new LibreOfficeConverter(Files.createFile(dir.resolve("fake-soffice")).toString(), 5);
        Path source = Files.writeString(dir.resolve("source.docx"), "<html><body>hi</body></html>");

        assertThatThrownBy(() -> c.toPdf(source, dir))
                .isInstanceOf(PdfConverter.ConversionException.class)
                .hasMessageContaining("바꾸지 못했어요");
        assertThat(dir.resolve("out")).doesNotExist();
    }

    @Test
    void 설정_잠금은_있던_값을_덮어쓴다() throws Exception {
        Path xcu = Files.createDirectories(dir.resolve("p/user")).resolve("registrymodifications.xcu");
        Files.writeString(xcu, "old");

        LibreOfficeConverter.lockSettings(dir.resolve("p"));

        assertThat(Files.readString(xcu)).startsWith("<?xml").contains("DisableMacrosExecution").doesNotContain("old<");
    }

    private static final String TYPES = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Types>"
            + "<Default Extension=\"xml\" ContentType=\"application/xml\"/></Types>";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";

    private static String rels(String type) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships>"
                + "<Relationship Id=\"r1\" Type=\"" + type + "\" Target=\"x\"/></Relationships>";
    }

    /** 이름, 내용을 번갈아 받아 ZIP 을 만들어요 */
    private Path zip(String... entries) throws Exception {
        Path file = Files.createTempFile(dir, "doc", ".docx");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file))) {
            for (int i = 0; i < entries.length; i += 2) {
                out.putNextEntry(new ZipEntry(entries[i]));
                boolean utf16 = entries[i + 1].contains("UTF-16");
                out.write(entries[i + 1].getBytes(utf16 ? StandardCharsets.UTF_16 : StandardCharsets.UTF_8));
            }
        }
        return file;
    }

    @Test
    void 평범한_docx_는_통과한다() throws Exception {
        Path file = zip("[Content_Types].xml", TYPES, "word/_rels/document.xml.rels", rels(REL + "image"),
                "word/document.xml", "<document>text/html 이라는 글이 본문에 있어도 괜찮아요</document>");

        assertThat(LibreOfficeConverter.htmlPartProblem(file)).isNull();
    }

    @Test
    void HTML_조각이_든_문서는_거절한다() throws Exception {
        String name = "word/_rels/document.xml.rels";
        for (Path file : new Path[] {
                zip(name, rels(REL + "aFChunk")),
                zip(name, rels(REL + "aF&#67;hunk")),
                zip(name, rels(REL + "aFChunk").replace("UTF-8", "UTF-16")),
                zip("word/chunk.MHT", "x"),
                zip("[Content_Types].xml", TYPES.replace("application/xml", "text/html")),
                zip(name, "<!DOCTYPE a [<!ENTITY e \"x\">]><a/>"),
                zip(name, "<broken"),
                zip(name, rels(" ".repeat(1024 * 1024))) }) {
            assertThat(LibreOfficeConverter.htmlPartProblem(file)).isNotNull();
        }
    }

    @Test
    void 깨진_zip_은_거절한다() throws Exception {
        Path file = Files.write(dir.resolve("broken.docx"), new byte[] { 'P', 'K', 3, 4, 1, 2, 3, 4, 5 });

        assertThat(LibreOfficeConverter.htmlPartProblem(file)).isNotNull();
    }

    @Test
    void 없으면_꺼진다() {
        var c = new LibreOfficeConverter(dir.resolve("없음").toString(), 5);

        assertThat(c.available()).isFalse();
        assertThatThrownBy(() -> c.toPdf(dir.resolve("a.pptx"), dir))
                .isInstanceOf(PdfConverter.ConversionException.class)
                .hasMessageContaining("LibreOffice");
    }
}
