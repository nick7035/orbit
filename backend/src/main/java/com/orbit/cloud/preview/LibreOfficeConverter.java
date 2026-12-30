package com.orbit.cloud.preview;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

/**
 * LibreOffice 를 화면 없이(headless) 실행해서 문서를 PDF 로 바꿔요.
 *
 * <pre>
 * soffice --headless --convert-to pdf --outdir 출력폴더 원본파일
 * </pre>
 *
 * <ul>
 *   <li>soffice 위치: {@code orbit.preview.soffice}(.env 의 SOFFICE_PATH) → PATH → 기본 설치 위치 순서로 찾아요.
 *       못 찾으면 {@link #available()} 이 false 이고, 미리보기만 꺼져요 (다른 기능은 그대로)</li>
 *   <li>변환하는 스레드마다 LibreOffice 설정 폴더를 따로 써서 여러 파일을 동시에 바꿀 수 있어요.
 *       폴더 이름에 프로세스 번호를 넣어서 한 PC 에서 서버를 둘 켜도 겹치지 않아요</li>
 *   <li>너무 오래 걸리면(orbit.preview.timeout-seconds) 강제로 멈춰요</li>
 *   <li>내용 앞부분이 확장자와 다르면(HTML 을 .docx 로 바꿔 올린 것 등) 바꾸지 않아요</li>
 *   <li>설정 폴더에 매크로·외부 링크를 막는 값을 매번 써 둬요</li>
 *   <li>문서 안에 HTML 조각(altChunk)이 있으면 바꾸지 않아요. 설정으로는 그 HTML 의 바깥 요청을 못 막아요</li>
 * </ul>
 */
@Component
public class LibreOfficeConverter implements PdfConverter {

    private static final Logger log = LoggerFactory.getLogger(LibreOfficeConverter.class);

    private static final String REJECTED = "이 문서는 미리보기로 바꾸지 못했어요. 내려받아서 열어 주세요";

    private static final String PROFILE_PREFIX = "orbit-soffice-profile-";
    /** 프로세스 번호가 있는 설정 폴더만. 번호 없는 예전 이름은 예전 서버가 쓰고 있을 수 있어요 */
    private static final Pattern PROFILE = Pattern.compile("^" + PROFILE_PREFIX + "(\\d{1,18})-.+$");

    private static final byte[] ZIP = { 'P', 'K', 3, 4 };
    private static final byte[] OLE2 = {
        (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1 };
    private static final byte[] RTF = { '{', '\\', 'r', 't', 'f' };

    private static final int MAX_ZIP_ENTRIES = 5000;
    private static final int MAX_XML_BYTES = 1024 * 1024;
    private static final List<String> HTML_NAMES = List.of(".htm", ".html", ".xhtml", ".mht", ".mhtml");
    private static final List<String> HTML_MARKS = List.of(
            "relationships/afchunk", "text/html", "application/xhtml+xml", "message/rfc822", "multipart/related");

    // Writer 의 Link: 0=안 함, 1=물어보기, 2=항상 / Calc 의 Link: 0=항상, 1=안 함, 2=물어보기
    private static final String LOCKED_SETTINGS = """
            <?xml version="1.0" encoding="UTF-8"?>
            <oor:items xmlns:oor="http://openoffice.org/2001/registry" xmlns:xs="http://www.w3.org/2001/XMLSchema" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
            <item oor:path="/org.openoffice.Office.Common/Security/Scripting"><prop oor:name="DisableMacrosExecution" oor:op="fuse"><value>true</value></prop></item>
            <item oor:path="/org.openoffice.Office.Common/Security/Scripting"><prop oor:name="MacroSecurityLevel" oor:op="fuse"><value>3</value></prop></item>
            <item oor:path="/org.openoffice.Office.Common/Security/Scripting"><prop oor:name="BlockUntrustedRefererLinks" oor:op="fuse"><value>true</value></prop></item>
            <item oor:path="/org.openoffice.Office.Common/Security/Scripting"><prop oor:name="DisableActiveContent" oor:op="fuse"><value>true</value></prop></item>
            <item oor:path="/org.openoffice.Office.Writer/Content/Update"><prop oor:name="Link" oor:op="fuse"><value>0</value></prop></item>
            <item oor:path="/org.openoffice.Office.Calc/Content/Update"><prop oor:name="Link" oor:op="fuse"><value>1</value></prop></item>
            </oor:items>
            """;

    private final Path soffice;
    private final long timeoutSeconds;

    public LibreOfficeConverter(@Value("${orbit.preview.soffice:}") String configured,
                                @Value("${orbit.preview.timeout-seconds:90}") long timeoutSeconds) {
        this.soffice = find(configured, System.getenv("PATH"), isWindows());
        this.timeoutSeconds = timeoutSeconds;
        if (soffice == null) {
            log.info("LibreOffice(soffice)를 찾지 못했어요. PPT·워드·엑셀 미리보기는 꺼져요. "
                    + "깔았다면 .env 에 SOFFICE_PATH 를 적어 주세요");
        } else {
            log.info("문서 미리보기에 LibreOffice 를 써요: {}", soffice);
        }
    }

    @Override
    public boolean available() {
        return soffice != null;
    }

    @Override
    public Path toPdf(Path input, Path workDir) {
        if (soffice == null) {
            throw new ConversionException("서버에 문서 변환 프로그램(LibreOffice)이 없어요");
        }
        Process p = null;
        try {
            byte[] head = head(input);
            if (!magicMatches(extOf(input), head)) {
                throw new ConversionException(REJECTED);
            }
            // LibreOffice 는 확장자가 아니라 내용을 보고 열어서(docx 를 .odt 로 바꿔 올려도 Word 로 열어요) ZIP 은 모두 확인해요
            String problem = magicMatches("docx", head) ? htmlPartProblem(input) : null;
            if (problem != null) {
                log.info("문서 미리보기를 거절했어요: {}", problem);
                throw new ConversionException(REJECTED);
            }
            Path out = Files.createDirectories(workDir.resolve("out"));
            Path profile = profileDir();
            lockSettings(profile);
            List<String> cmd = List.of(
                    soffice.toString(),
                    "-env:UserInstallation=" + profile.toUri(),
                    "--headless", "--invisible", "--nodefault", "--nologo", "--nolockcheck", "--norestore",
                    "--convert-to", "pdf",
                    "--outdir", out.toString(),
                    input.toString());
            p = new ProcessBuilder(cmd)
                    .redirectErrorStream(true)
                    .redirectOutput(workDir.resolve("soffice.log").toFile())
                    .start();
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                kill(p);
                throw new ConversionException("문서가 커서 시간 안에 바꾸지 못했어요");
            }
            Path pdf = out.resolve(baseName(input) + ".pdf");
            if (p.exitValue() != 0 || !Files.isRegularFile(pdf) || Files.size(pdf) == 0) {
                log.warn("PDF 변환 실패 (종료 코드 {}): {}", p.exitValue(), tail(workDir.resolve("soffice.log")));
                throw new ConversionException(REJECTED);
            }
            return pdf;
        } catch (IOException e) {
            throw new ConversionException("미리보기를 만들지 못했어요", e);
        } catch (InterruptedException e) {
            kill(p); // 서버가 꺼질 때 soffice 가 남지 않게
            Thread.currentThread().interrupt();
            throw new ConversionException("미리보기를 만드는 중에 서버가 멈췄어요", e);
        }
    }

    /** 자식까지 강제로 끝내고, 파일을 놓을 때까지 잠깐 기다려요 */
    static void kill(Process p) {
        if (p == null) {
            return;
        }
        // 부모를 먼저 끝내면 자식을 찾을 수 없어서, 목록부터 잡아 둬요
        List<ProcessHandle> children = p.descendants().toList();
        children.forEach(ProcessHandle::destroyForcibly);
        p.destroyForcibly();
        try {
            // Windows 에서 onExit 은 끝나는 중인 프로세스를 이미 끝난 것으로 보고 일찍 돌아올 수 있어서, 부모는 waitFor 로 기다려요
            if (!p.waitFor(5, TimeUnit.SECONDS)) {
                log.warn("LibreOffice 가 끝나지 않았어요");
                return;
            }
            CompletableFuture.allOf(children.stream().map(ProcessHandle::onExit).toArray(CompletableFuture[]::new))
                    .get(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            log.warn("LibreOffice 가 끝나지 않았어요: {}", e.toString());
        }
    }

    @PostConstruct
    void deleteStaleProfiles() {
        deleteProfiles(tmpDir(), pid -> ProcessHandle.of(pid).map(h -> !h.isAlive()).orElse(true));
    }

    @PreDestroy
    void deleteOwnProfiles() {
        long mine = ProcessHandle.current().pid();
        deleteProfiles(tmpDir(), pid -> pid == mine);
    }

    /** 설정 폴더 중 프로세스 번호가 조건에 맞는 것을 지워요. 못 지워도 괜찮아요 */
    static void deleteProfiles(Path tmp, LongPredicate remove) {
        try (Stream<Path> children = Files.list(tmp)) {
            children.filter(Files::isDirectory).forEach(dir -> {
                Matcher m = PROFILE.matcher(dir.getFileName().toString());
                if (m.matches() && remove.test(Long.parseLong(m.group(1)))) {
                    deleteTree(dir);
                }
            });
        } catch (IOException | RuntimeException e) {
            log.debug("LibreOffice 설정 폴더를 치우지 못했어요: {}", e.toString());
        }
    }

    private static void deleteTree(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException | RuntimeException e) {
            log.debug("폴더를 지우지 못했어요 ({}): {}", dir, e.toString());
        }
    }

    private static Path tmpDir() {
        return Path.of(System.getProperty("java.io.tmpdir"));
    }

    /** 파일 앞부분이 확장자가 말하는 형식인지. 모르는 확장자는 false */
    static boolean magicMatches(String ext, byte[] head) {
        byte[] magic = switch (ext) {
            case "pptx", "docx", "xlsx", "odp", "odt", "ods" -> ZIP;
            case "ppt", "doc", "xls" -> OLE2;
            case "rtf" -> RTF;
            default -> null;
        };
        return magic != null && head.length >= magic.length
                && Arrays.equals(head, 0, magic.length, magic, 0, magic.length);
    }

    /**
     * ZIP 문서 안에 HTML 조각이 들었는지. 문제가 없으면 null, 있으면 이유.
     * 관계 파일은 글자 참조(&amp;#67;)나 UTF-16 으로 숨길 수 있어서 XML 로 읽은 값을 봐요.
     */
    static String htmlPartProblem(Path file) {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            if (zip.size() > MAX_ZIP_ENTRIES) {
                return "항목이 너무 많아요";
            }
            for (ZipEntry entry : zip.stream().toList()) {
                String name = entry.getName().toLowerCase(Locale.ROOT);
                if (HTML_NAMES.stream().anyMatch(name::endsWith)) {
                    return "HTML 항목이 있어요";
                }
                if (!name.endsWith(".rels") && !name.equals("[content_types].xml")) {
                    continue;
                }
                byte[] xml;
                try (InputStream in = zip.getInputStream(entry)) {
                    xml = in.readNBytes(MAX_XML_BYTES + 1);
                }
                if (xml.length > MAX_XML_BYTES) {
                    return "관계 파일이 너무 커요";
                }
                if (declaresHtml(xml)) {
                    return "HTML 조각을 가리키는 선언이 있어요";
                }
            }
            return null;
        } catch (IOException | XMLStreamException | RuntimeException e) {
            return "ZIP 이나 그 안의 XML 을 읽지 못했어요 (" + e.getClass().getSimpleName() + ")";
        }
    }

    private static boolean declaresHtml(byte[] xml) throws XMLStreamException {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        XMLStreamReader r = factory.createXMLStreamReader(new ByteArrayInputStream(xml));
        while (r.hasNext()) {
            int event = r.next();
            if (event == XMLStreamConstants.DTD) {
                return true; // 정상 문서에는 DTD 가 없어요
            }
            if (event == XMLStreamConstants.START_ELEMENT) {
                for (int i = 0; i < r.getAttributeCount(); i++) {
                    String value = r.getAttributeValue(i).toLowerCase(Locale.ROOT);
                    if (HTML_MARKS.stream().anyMatch(value::contains)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static byte[] head(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return in.readNBytes(8);
        }
    }

    private static String extOf(Path p) {
        String n = p.getFileName().toString();
        return n.substring(n.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    }

    /** 설정 폴더에 잠금 값을 써요. LibreOffice 가 값을 바꿨을 수 있어서 변환할 때마다 덮어써요 */
    static void lockSettings(Path profile) throws IOException {
        Path user = Files.createDirectories(profile.resolve("user"));
        Files.writeString(user.resolve("registrymodifications.xcu"), LOCKED_SETTINGS);
    }

    /** 스레드마다 따로 쓰는 LibreOffice 설정 폴더 (한 스레드는 한 번에 하나만 바꿔요) */
    static Path profileDir() {
        String name = Thread.currentThread().getName().replaceAll("[^A-Za-z0-9_-]", "_");
        return tmpDir().resolve(PROFILE_PREFIX + ProcessHandle.current().pid() + "-" + name);
    }

    private static String baseName(Path p) {
        String n = p.getFileName().toString();
        int dot = n.lastIndexOf('.');
        return dot < 0 ? n : n.substring(0, dot);
    }

    private static String tail(Path logFile) {
        try {
            String s = Files.readString(logFile);
            return s.length() > 500 ? s.substring(s.length() - 500) : s;
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    /** soffice 실행 파일 찾기: 설정 → PATH → 기본 설치 위치. 없으면 null */
    static Path find(String configured, String pathEnv, boolean windows) {
        if (configured != null && !configured.isBlank()) {
            Path p = Path.of(configured.strip());
            return Files.isRegularFile(p) ? p : null;
        }
        List<Path> candidates = new ArrayList<>();
        List<String> names = windows ? List.of("soffice.exe", "soffice.com") : List.of("soffice", "libreoffice");
        if (pathEnv != null) {
            for (String dir : pathEnv.split(File.pathSeparator)) {
                for (String n : names) {
                    try {
                        candidates.add(Path.of(dir.strip(), n));
                    } catch (InvalidPathException ignored) {
                        // PATH 에 이상한 값이 있어도 건너뛰어요
                    }
                }
            }
        }
        List<String> defaults = windows
                ? List.of("C:\\Program Files\\LibreOffice\\program\\soffice.exe",
                        "C:\\Program Files (x86)\\LibreOffice\\program\\soffice.exe")
                : List.of("/usr/bin/soffice", "/usr/lib/libreoffice/program/soffice",
                        "/opt/libreoffice/program/soffice", "/Applications/LibreOffice.app/Contents/MacOS/soffice");
        defaults.forEach(d -> candidates.add(Path.of(d)));
        return candidates.stream().filter(Files::isRegularFile).findFirst().orElse(null);
    }
}
