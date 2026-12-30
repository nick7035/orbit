package com.orbit.cloud;

import java.util.Locale;
import java.util.Set;

import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;

/** 파일 종류 판단 (아이콘, 미리보기 가능 여부, 미리보기 때 보낼 Content-Type) */
final class FileTypes {

    private FileTypes() {
    }

    private static final Set<String> TEXT_EXT = Set.of(
            "txt", "md", "csv", "log", "json", "xml", "yml", "yaml", "sql", "java", "kt", "js", "jsx", "ts", "tsx",
            "py", "c", "h", "cpp", "cs", "go", "rs", "rb", "php", "sh", "bat", "css", "scss", "html", "htm", "vue",
            "properties", "gradle", "env", "ini", "toml", "mdc");
    private static final Set<String> IMAGE_SAFE = Set.of(
            "image/png", "image/jpeg", "image/gif", "image/webp", "image/bmp", "image/avif");

    static String ext(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** Content-Type 헤더로 쓸 수 있는 값이면 해석해서, 아니면(깨진 값·와일드카드) null */
    static MediaType parseMime(String value) {
        try {
            MediaType type = MediaType.parseMediaType(value);
            return type.isWildcardType() || type.isWildcardSubtype() ? null : type;
        } catch (InvalidMediaTypeException e) {
            return null;
        }
    }

    /** 브라우저가 보낸 종류가 비어 있거나 octet-stream 이거나 쓸 수 없는 값이면 확장자로 추측해요 */
    static String detectMime(String name, String declared) {
        if (declared != null && !declared.isBlank() && !declared.equals(MediaType.APPLICATION_OCTET_STREAM_VALUE)
                && declared.length() <= 100 && parseMime(declared) != null) {
            return declared;
        }
        return MediaTypeFactory.getMediaType(name).map(MediaType::toString)
                .orElse(MediaType.APPLICATION_OCTET_STREAM_VALUE);
    }

    static String kind(String name, String mime) {
        String m = mime == null ? "" : mime;
        String e = ext(name);
        if (m.startsWith("image/")) {
            return "IMAGE";
        }
        if (m.startsWith("video/")) {
            return "VIDEO";
        }
        if (m.startsWith("audio/")) {
            return "AUDIO";
        }
        if (m.equals("application/pdf")) {
            return "PDF";
        }
        if (Set.of("ppt", "pptx", "key", "odp").contains(e)) {
            return "SLIDE";
        }
        if (Set.of("xls", "xlsx", "ods", "numbers").contains(e)) {
            return "SHEET";
        }
        if (Set.of("doc", "docx", "hwp", "hwpx", "odt", "rtf", "pages").contains(e)) {
            return "DOC";
        }
        if (Set.of("zip", "7z", "rar", "tar", "gz", "tgz").contains(e)) {
            return "ARCHIVE";
        }
        if (m.startsWith("text/") || TEXT_EXT.contains(e) || m.equals("application/json")) {
            return "TEXT";
        }
        return "OTHER";
    }

    /** LibreOffice 로 PDF 로 바꿔서 미리볼 수 있는 문서 (PPT·워드·엑셀). HWP 는 아직 안 돼요 */
    private static final Set<String> CONVERTIBLE_EXT = Set.of(
            "ppt", "pptx", "odp", "doc", "docx", "odt", "rtf", "xls", "xlsx", "ods");

    static boolean convertible(String name) {
        return CONVERTIBLE_EXT.contains(ext(name));
    }

    static boolean previewable(String name, String mime) {
        return switch (kind(name, mime)) {
            case "IMAGE" -> IMAGE_SAFE.contains(mime);
            case "VIDEO", "AUDIO", "PDF", "TEXT" -> true;
            default -> false;
        };
    }

    /**
     * 미리보기(inline)로 보낼 때의 Content-Type.
     * HTML·SVG 같은 것은 스크립트가 실행되지 않게 글자(text/plain)로 보내요.
     */
    static String inlineContentType(String name, String mime) {
        return switch (kind(name, mime)) {
            case "TEXT" -> "text/plain;charset=UTF-8";
            case "IMAGE" -> IMAGE_SAFE.contains(mime) ? mime : MediaType.APPLICATION_OCTET_STREAM_VALUE;
            default -> mime;
        };
    }
}
