package com.orbit.market.profile;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.AfterCommit;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.market.common.MarketCodes;
import com.orbit.market.common.MarketCodes.Category;
import com.orbit.market.profile.WorkDtos.File;
import com.orbit.market.profile.WorkDtos.Link;
import com.orbit.market.profile.WorkDtos.LinkForm;
import com.orbit.market.profile.WorkDtos.Work;
import com.orbit.market.profile.WorkDtos.WorkForm;
import com.orbit.market.profile.WorkRepository.FileRow;
import com.orbit.market.profile.WorkRepository.LinkRow;
import com.orbit.market.profile.WorkRepository.WorkRow;

/**
 * 직접 등록 작업물 (나를 어필하기). 노션·드라이브·GitHub 링크와 PDF·이미지 파일을 담아요.
 *
 * <p>고치기는 그 프로필을 고칠 수 있는 사람만 (개인: 본인, 팀: 팀장·관리자 — {@link ProfileService#requireOwner}).
 * 보기는 공개 프로필의 공개 작업물이면 누구나.
 */
@Service
public class WorkService {

    private static final int MAX_LINKS = 10;
    private static final int MAX_FILES = 10;
    private static final long MAX_FILE_BYTES = 20L * 1024 * 1024;
    /** 브라우저에서 바로 보여 줘도 안전한 종류. SVG·HTML 은 스크립트가 들어갈 수 있어서 내려받기로만 */
    private static final Set<String> INLINE_TYPES = Set.of("image/png", "image/jpeg", "image/gif", "image/webp",
            "application/pdf");

    private final WorkRepository works;
    private final ProfileService profiles;
    private final ProfileRepository profileRepo;
    private final StorageService storage;
    private final WorkFileSigner signer;

    public WorkService(WorkRepository works, ProfileService profiles, ProfileRepository profileRepo,
                       StorageService storage, WorkFileSigner signer) {
        this.works = works;
        this.profiles = profiles;
        this.profileRepo = profileRepo;
        this.storage = storage;
        this.signer = signer;
    }

    // ── 보기 ─────────────────────────────────────────────

    /** 한 프로필의 작업물. 고칠 수 있는 사람이면 비공개까지 */
    @Transactional(readOnly = true)
    public List<Work> list(long profileId, Long userId) {
        ProfileDtos.Profile p = profileRepo.find(profileId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MARKET_PROFILE_NOT_FOUND));
        boolean mine = profiles.canManage(p, userId);
        if (!mine && !p.isPublic()) {
            return List.of();
        }
        return views(works.ofProfile(profileId, !mine), mine ? userId : null);
    }

    /** 작업물 행들을 화면 모양으로 (링크·파일을 한 번에 불러요). 공개 화면용 */
    public List<Work> views(List<WorkRow> rows) {
        return views(rows, null);
    }

    /** editor 가 있으면 그 사람에게 묶인 파일 주소를 줘요 (비공개 작업물도 열리게) */
    private List<Work> views(List<WorkRow> rows, Long editor) {
        List<Long> ids = rows.stream().map(WorkRow::id).toList();
        Map<Long, List<LinkRow>> links = works.linksOf(ids);
        Map<Long, List<FileRow>> files = works.filesOf(ids);
        return rows.stream().map(w -> {
            List<File> fs = files.getOrDefault(w.id(), List.of()).stream().map(f -> fileView(f, editor)).toList();
            String cover = fs.stream().filter(File::image).map(File::viewUrl).findFirst().orElse(null);
            List<Link> ls = links.getOrDefault(w.id(), List.of()).stream()
                    .map(l -> new Link(l.id(), l.title(), l.url(), l.kind())).toList();
            return new Work(w.id(), w.profileId(), w.title(), w.summary(), w.category(), w.isPublic(), w.sortOrder(),
                    cover, ls, fs, w.createdAt());
        }).toList();
    }

    private File fileView(FileRow f, Long editor) {
        String mime = f.mimeType() == null ? "" : f.mimeType().toLowerCase(Locale.ROOT);
        boolean viewable = INLINE_TYPES.contains(mime);
        return new File(f.id(), f.name(), f.sizeBytes(), f.mimeType(), viewable, viewable && mime.startsWith("image/"),
                "/api/market/work-files/" + f.id() + "/content?token=" + (editor == null ? signer.sign(f.id()) : signer.sign(f.id(), editor)), f.createdAt());
    }

    // ── 만들기·고치기·지우기 ──────────────────────────────

    @Transactional
    public Work create(long profileId, long userId, WorkForm form) {
        profiles.requireOwner(profileId, userId);
        Category c = MarketCodes.parse(Category.class, form.category(), "분야");
        List<LinkRow> links = links(form.links());
        long id = works.insert(profileId, form.title().strip(), blank(form.summary()), c == null ? null : c.name(),
                form.isPublic() == null || form.isPublic(), form.sortOrder() == null ? 0 : form.sortOrder(), userId);
        works.replaceLinks(id, links);
        return one(id, userId);
    }

    @Transactional
    public Work update(long workId, long userId, WorkForm form) {
        WorkRow w = own(workId, userId);
        Category c = MarketCodes.parse(Category.class, form.category(), "분야");
        List<LinkRow> links = links(form.links());
        works.update(workId, form.title().strip(), blank(form.summary()), c == null ? null : c.name(),
                form.isPublic() == null ? w.isPublic() : form.isPublic(),
                form.sortOrder() == null ? w.sortOrder() : form.sortOrder());
        works.replaceLinks(workId, links);
        return one(workId, userId);
    }

    @Transactional
    public void delete(long workId, long userId) {
        own(workId, userId);
        List<String> keys = works.storageKeysOf(workId);
        works.delete(workId);
        AfterCommit.run(() -> keys.forEach(this::deleteQuietly));
    }

    // ── 파일 ─────────────────────────────────────────────

    @Transactional
    public Work addFile(long workId, long userId, MultipartFile file) {
        own(workId, userId);
        if (file == null || file.isEmpty()) {
            throw bad("올릴 파일을 골라 주세요");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw bad("작업물 파일은 20MB 까지 올릴 수 있어요");
        }
        if (works.fileCount(workId) >= MAX_FILES) {
            throw bad("작업물 하나에 파일은 " + MAX_FILES + "개까지예요");
        }
        String name = file.getOriginalFilename() == null || file.getOriginalFilename().isBlank()
                ? "파일" : file.getOriginalFilename();
        if (name.length() > 255) {
            name = name.substring(name.length() - 255);
        }
        StorageService.StoredObject saved;
        try (InputStream in = file.getInputStream()) {
            saved = storage.save(in);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "파일을 저장하지 못했어요. 다시 시도해 주세요");
        }
        works.insertFile(workId, name, saved.key(), saved.sizeBytes(), safeMime(file));
        return one(workId, userId);
    }

    @Transactional
    public Work deleteFile(long fileId, long userId) {
        FileRow f = works.file(fileId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "파일을 찾을 수 없어요"));
        own(f.workId(), userId);
        works.deleteFile(fileId);
        AfterCommit.run(() -> deleteQuietly(f.storageKey()));
        return one(f.workId(), userId);
    }

    /**
     * 서명 주소로 파일 열기 (로그인 없이: &lt;img&gt;·새 창에서 열려야 해서).
     * 열 때 다시 봐요: 작업물과 프로필이 공개면 누구나, 아니면 주소를 받은 사람이 아직 고칠 수 있을 때만.
     */
    @Transactional(readOnly = true)
    public Content content(long fileId, String token) {
        WorkFileSigner.Link link = signer.verify(token);
        if (link == null || link.fileId() != fileId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "링크가 지났거나 올바르지 않아요. 화면을 새로 고쳐 주세요");
        }
        FileRow f = works.file(fileId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "파일을 찾을 수 없어요"));
        WorkRow w = works.find(f.workId()).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "파일을 찾을 수 없어요"));
        ProfileDtos.Profile p = profileRepo.find(w.profileId()).orElse(null);
        boolean open = p != null && p.isPublic() && w.isPublic();
        if (!open && (p == null || link.userId() == null || !profiles.canManage(p, link.userId()))) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "비공개로 바뀐 작업물이에요");
        }
        String mime = f.mimeType() == null ? "" : f.mimeType().toLowerCase(Locale.ROOT);
        return new Content(f.name(), INLINE_TYPES.contains(mime) ? mime : null, storage.load(f.storageKey()));
    }

    /** inlineType 이 null 이면 내려받기로 보내요 */
    public record Content(String name, String inlineType, Resource resource) {
    }

    // ── 도움 ─────────────────────────────────────────────

    private Work one(long workId, long userId) {
        return views(List.of(works.find(workId).orElseThrow()), userId).getFirst();
    }

    /** 이 작업물을 고칠 수 있어야 해요. 없으면 404 */
    private WorkRow own(long workId, long userId) {
        WorkRow w = works.find(workId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "작업물을 찾을 수 없어요"));
        profiles.requireOwner(w.profileId(), userId);
        return w;
    }

    /** 링크 검사 + 종류 정하기 */
    /**
     * 저장할 파일 종류. 바로 보여 주는 종류(사진·PDF)라고 적혀 왔으면 파일 앞부분이 정말 그 종류인지 봐요.
     * 다르면 내려받기로만 열리게 바꿔요 (이름만 바꾼 HTML 이 사진처럼 열리지 않게)
     */
    private static String safeMime(MultipartFile file) {
        String declared = file.getContentType() == null ? "" : file.getContentType().toLowerCase(Locale.ROOT).strip();
        if (declared.isEmpty()) {
            return null;
        }
        if (declared.length() > 100) {
            return "application/octet-stream";
        }
        if (!INLINE_TYPES.contains(declared)) {
            return declared;
        }
        byte[] head;
        try (InputStream in = file.getInputStream()) {
            head = in.readNBytes(12);
        } catch (IOException e) {
            return "application/octet-stream";
        }
        return magicMatches(declared, head) ? declared : "application/octet-stream";
    }

    private static boolean magicMatches(String mime, byte[] h) {
        return switch (mime) {
            case "image/png" -> startsWith(h, 0x89, 'P', 'N', 'G');
            case "image/jpeg" -> startsWith(h, 0xFF, 0xD8, 0xFF);
            case "image/gif" -> startsWith(h, 'G', 'I', 'F', '8');
            case "image/webp" -> startsWith(h, 'R', 'I', 'F', 'F') && h.length >= 12
                    && h[8] == 'W' && h[9] == 'E' && h[10] == 'B' && h[11] == 'P';
            case "application/pdf" -> startsWith(h, '%', 'P', 'D', 'F');
            default -> false;
        };
    }

    private static boolean startsWith(byte[] h, int... sig) {
        if (h.length < sig.length) {
            return false;
        }
        for (int i = 0; i < sig.length; i++) {
            if ((h[i] & 0xFF) != sig[i]) {
                return false;
            }
        }
        return true;
    }

    private static List<LinkRow> links(List<LinkForm> forms) {
        List<LinkRow> out = new ArrayList<>();
        if (forms == null) {
            return out;
        }
        for (LinkForm f : forms) {
            if (f == null || f.url() == null || f.url().isBlank()) {
                continue;
            }
            String url = f.url().strip();
            if (url.length() > 1000) {
                throw bad("링크 주소는 1000자까지예요");
            }
            String host;
            try {
                URI u = URI.create(url);
                String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
                if (!scheme.equals("http") && !scheme.equals("https") || u.getHost() == null) {
                    throw bad("링크는 http:// 또는 https:// 로 시작하는 주소만 넣을 수 있어요");
                }
                host = u.getHost().toLowerCase(Locale.ROOT);
            } catch (IllegalArgumentException e) {
                throw bad("링크 주소가 올바르지 않아요: " + url);
            }
            String title = f.title() == null || f.title().isBlank() ? null : f.title().strip();
            out.add(new LinkRow(0, 0, title, url, kindOf(host)));
        }
        if (out.size() > MAX_LINKS) {
            throw bad("링크는 " + MAX_LINKS + "개까지 넣을 수 있어요");
        }
        return out;
    }

    static String kindOf(String host) {
        if (host.endsWith("notion.so") || host.endsWith("notion.site")) {
            return "NOTION";
        }
        if (host.equals("drive.google.com") || host.equals("docs.google.com")) {
            return "DRIVE";
        }
        if (host.equals("github.com") || host.endsWith(".github.io")) {
            return "GITHUB";
        }
        if (host.endsWith("figma.com")) {
            return "FIGMA";
        }
        if (host.endsWith("youtube.com") || host.equals("youtu.be")) {
            return "YOUTUBE";
        }
        return "OTHER";
    }

    private void deleteQuietly(String key) {
        try {
            storage.delete(key);
        } catch (RuntimeException ignored) {
            // 저장소 정리는 실패해도 괜찮아요 (목록에서는 이미 빠졌어요)
        }
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }
}
