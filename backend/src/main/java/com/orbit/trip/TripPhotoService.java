package com.orbit.trip;

import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.AfterCommit;
import com.orbit.common.ApiException;
import com.orbit.common.Josa;
import com.orbit.common.TeamLookup;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * 여행 사진첩 (팀 클라우드 대신).
 * <ul>
 *   <li>팀원 누구나 올리고, 지우기·설명 고치기는 올린 사람과 팀장·관리자만</li>
 *   <li>찍은 날은 JPG 사진 정보(EXIF)에서 읽고, 없으면 올린 날(한국 시간)이에요. 나중에 날짜를 고칠 수 있어요</li>
 *   <li>사진 주소는 무작위 32글자라 로그인 없이 img 태그로 보여요 (대표 사진과 같은 방식)</li>
 *   <li>"대표 사진으로" 는 사진 내용을 복사해서 쓰니까, 사진을 지워도 대표 사진은 남아요</li>
 * </ul>
 */
@Service
public class TripPhotoService {

    static final String PHOTO_PREFIX = "/api/trip/photos/";
    static final long MAX_PHOTO_BYTES = 10L * 1024 * 1024;
    static final int MAX_PER_UPLOAD = 20;
    static final int MAX_PER_TRIP = 1000;
    static final int MAX_CAPTION = 200;
    static final String NOT_READY = "사진첩은 DB 업데이트(V60 마이그레이션) 뒤에 쓸 수 있어요. 팀장에게 알려 주세요.";
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final TripPhotoRepository photos;
    private final TripRepository trips;
    private final TripService tripService;
    private final TeamLookup team;
    private final StorageService storage;
    private final Clock clock;
    private final TransactionTemplate tx;

    public TripPhotoService(TripPhotoRepository photos, TripRepository trips, TripService tripService, TeamLookup team,
                            StorageService storage, Clock clock, TransactionTemplate tx) {
        this.photos = photos;
        this.trips = trips;
        this.tripService = tripService;
        this.team = team;
        this.storage = storage;
        this.clock = clock;
        this.tx = tx;
    }

    // ── 화면에 보낼 모양 ─────────────────────────────

    public record Photo(long id, String url, LocalDate takenOn, LocalDateTime takenAt, String caption, Long uploaderId,
                        String uploaderName, boolean canEdit, Instant createdAt) {
    }

    public record Album(boolean ready, boolean canManage, LocalDate startDate, LocalDate endDate, List<Photo> photos,
                        int maxPerUpload, long maxBytes) {
    }

    public record PhotoPatch(String caption, LocalDate takenOn) {
    }

    // ── 사진첩 ─────────────────────────────────────

    @Transactional
    public Album album(long teamId, long userId) {
        tripService.requireTravel(teamId, userId);
        boolean manager = team.canManage(teamId, userId);
        TripRepository.InfoRow info = trips.info(teamId);
        if (!photos.ready()) {
            return new Album(false, manager, info.startDate(), info.endDate(), List.of(), MAX_PER_UPLOAD, MAX_PHOTO_BYTES);
        }
        List<TripPhotoRepository.Photo> rows = photos.list(teamId);
        Map<Long, UserBrief> names = names(teamId, rows);
        List<Photo> list = rows.stream().map(p -> view(p, names, userId, manager)).toList();
        return new Album(true, manager, info.startDate(), info.endDate(), list, MAX_PER_UPLOAD, MAX_PHOTO_BYTES);
    }

    /**
     * 사진 여러 장 올리기 (한 번에 {@value #MAX_PER_UPLOAD}장, 한 장 10MB 까지, PNG·JPG·WEBP).
     * 모두 먼저 확인하고 저장해요: 한 장이라도 안 되면 아무것도 올리지 않아요.
     * 파일을 저장소로 보내는 동안에는 DB 를 잡지 않아요. 개수는 기록하기 직전에 잠그고 다시 세요.
     */
    public List<Photo> upload(long teamId, long userId, List<MultipartFile> files) {
        tripService.requireTravel(teamId, userId);
        requireReady();
        List<MultipartFile> list = files == null ? List.of() : files.stream().filter(f -> f != null && !f.isEmpty()).toList();
        if (list.isEmpty()) {
            throw bad("올릴 사진을 골라 주세요");
        }
        if (list.size() > MAX_PER_UPLOAD) {
            throw bad("사진은 한 번에 " + MAX_PER_UPLOAD + "장까지 올릴 수 있어요");
        }
        requireRoom(teamId, list.size());
        List<Checked> checked = new ArrayList<>();
        for (MultipartFile f : list) {
            checked.add(check(f));
        }
        LocalDate today = LocalDate.now(clock.withZone(KST));
        List<StorageService.StoredObject> saved = new ArrayList<>();
        Runnable discard = () -> saved.forEach(s -> storage.deleteQuietly(s.key()));
        AtomicBoolean recording = new AtomicBoolean();
        try {
            for (Checked c : checked) {
                try (InputStream in = c.file().getInputStream()) {
                    saved.add(storage.save(in));
                } catch (IOException e) {
                    throw new BusinessException(ErrorCode.INTERNAL_ERROR, "사진을 저장하지 못했어요. 다시 시도해 주세요");
                }
            }
            return tx.execute(status -> {
                // 여기부터는 되돌려졌을 때만 지워요 (저장됐는지 모를 때 파일만 지우지 않게)
                if (TransactionSynchronizationManager.isSynchronizationActive()) {
                    AfterCommit.onRollback(discard);
                    recording.set(true);
                }
                return record(teamId, userId, checked, saved, today);
            });
        } catch (RuntimeException | Error e) {
            if (!recording.get()) {
                discard.run();
            }
            throw e;
        }
    }

    private void requireRoom(long teamId, int more) {
        if (photos.count(teamId) + more > MAX_PER_TRIP) {
            throw bad("여행 하나에 사진은 " + MAX_PER_TRIP + "장까지 올릴 수 있어요");
        }
    }

    /** 저장소에 올린 사진을 기록해요. 여행 정보 행을 잠가서 동시에 올려도 1,000장을 넘지 않아요 */
    private List<Photo> record(long teamId, long userId, List<Checked> checked,
                               List<StorageService.StoredObject> stored, LocalDate today) {
        trips.lockCover(teamId);
        // 올리는 동안 팀에서 빠졌을 수 있어요
        tripService.requireTravel(teamId, userId);
        requireRoom(teamId, checked.size());
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < checked.size(); i++) {
            Checked c = checked.get(i);
            StorageService.StoredObject saved = stored.get(i);
            LocalDate takenOn = c.takenAt() == null ? today : c.takenAt().toLocalDate();
            ids.add(photos.insert(teamId, newToken(), saved.key(), c.mime(), saved.sizeBytes(), takenOn, c.takenAt(),
                    userId));
        }
        boolean manager = team.canManage(teamId, userId);
        List<TripPhotoRepository.Photo> rows = ids.stream().map(id -> photos.find(teamId, id).orElseThrow()).toList();
        Map<Long, UserBrief> names = names(teamId, rows);
        return rows.stream().map(p -> view(p, names, userId, manager)).toList();
    }

    /** 설명·찍은 날 고치기 (올린 사람, 팀장·관리자) */
    @Transactional
    public Photo patch(long teamId, long userId, long photoId, PhotoPatch req) {
        TripPhotoRepository.Photo p = editable(teamId, userId, photoId);
        if (req.caption() != null) {
            String caption = req.caption().strip();
            if (caption.length() > MAX_CAPTION) {
                throw bad("사진 설명은 " + MAX_CAPTION + "자까지 쓸 수 있어요");
            }
            photos.updateCaption(teamId, photoId, caption.isEmpty() ? null : caption);
        }
        if (req.takenOn() != null && !req.takenOn().equals(p.takenOn())) {
            photos.updateTakenOn(teamId, photoId, req.takenOn());
        }
        TripPhotoRepository.Photo saved = photos.find(teamId, photoId).orElseThrow();
        return view(saved, names(teamId, List.of(saved)), userId, team.canManage(teamId, userId));
    }

    /** 지우기 (올린 사람, 팀장·관리자). 사진 내용은 commit 뒤에 지워요 */
    @Transactional
    public void delete(long teamId, long userId, long photoId) {
        TripPhotoRepository.Photo p = editable(teamId, userId, photoId);
        photos.delete(teamId, photoId);
        AfterCommit.run(() -> storage.deleteQuietly(p.storageKey()));
    }

    /** 이 사진을 여행 대표 사진으로 (팀장·관리자). 내용을 복사해서 써요 */
    @Transactional
    public TripDtos.CoverResponse useAsCover(long teamId, long userId, long photoId) {
        tripService.requireTravel(teamId, userId);
        requireReady();
        if (!team.canManage(teamId, userId)) {
            throw ApiException.forbidden("대표 사진은 팀장·관리자만 바꿀 수 있어요.");
        }
        TripPhotoRepository.Photo p = photos.find(teamId, photoId).orElseThrow(() -> ApiException.notFound("사진"));
        StorageService.StoredObject copy;
        try (InputStream in = storage.load(p.storageKey()).getInputStream()) {
            copy = storage.save(in);
        } catch (IOException | RuntimeException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "사진을 불러오지 못했어요. 다시 시도해 주세요");
        }
        AfterCommit.onRollback(() -> storage.deleteQuietly(copy.key()));
        String old = trips.lockCover(teamId);
        if (!team.canManage(teamId, userId)) {
            // 사진을 복사하는 동안 권한이 바뀌었을 수 있어요
            throw ApiException.forbidden("대표 사진은 팀장·관리자만 바꿀 수 있어요.");
        }
        String token = newToken();
        trips.updateCover(teamId, token, copy.key(), p.mimeType());
        if (old != null) {
            AfterCommit.run(() -> storage.deleteQuietly(old));
        }
        return new TripDtos.CoverResponse(TripService.COVER_PREFIX + token);
    }

    /** 사진 보기 (로그인 없이). 주소의 token 은 무작위 32글자예요 */
    @Transactional(readOnly = true)
    public TripPhotoRepository.Photo byToken(String token) {
        if (token == null || !token.matches("[0-9a-f]{32}") || !photos.ready()) {
            throw ApiException.notFound("사진");
        }
        return photos.byToken(token).orElseThrow(() -> ApiException.notFound("사진"));
    }

    public Resource load(TripPhotoRepository.Photo photo) {
        return storage.load(photo.storageKey());
    }

    // ── 도움 함수 ─────────────────────────────────────

    record Checked(MultipartFile file, String mime, LocalDateTime takenAt) {
    }

    private Checked check(MultipartFile f) {
        String name = f.getOriginalFilename() == null ? "사진" : f.getOriginalFilename();
        if (f.getSize() > MAX_PHOTO_BYTES) {
            throw bad(Josa.attach("'" + name + "'", "은", "는") + " 10MB 가 넘어요. 10MB 까지 올릴 수 있어요");
        }
        byte[] head;
        try (InputStream in = f.getInputStream()) {
            head = in.readNBytes(ExifDate.HEAD_BYTES);
        } catch (IOException e) {
            throw bad("사진을 읽지 못했어요. 다시 시도해 주세요");
        }
        String mime = TripService.sniff(head.length >= 12 ? java.util.Arrays.copyOf(head, 12) : head);
        if (mime == null) {
            throw bad(Josa.attach("'" + name + "'", "은", "는") + " 올릴 수 없어요. PNG·JPG·WEBP 사진만 올릴 수 있어요");
        }
        LocalDateTime takenAt = "image/jpeg".equals(mime) ? ExifDate.read(head).orElse(null) : null;
        return new Checked(f, mime, takenAt);
    }

    private TripPhotoRepository.Photo editable(long teamId, long userId, long photoId) {
        tripService.requireTravel(teamId, userId);
        requireReady();
        TripPhotoRepository.Photo p = photos.find(teamId, photoId).orElseThrow(() -> ApiException.notFound("사진"));
        if (!canEdit(p, userId, team.canManage(teamId, userId))) {
            throw ApiException.forbidden("내가 올린 사진만 고치거나 지울 수 있어요. 팀장·관리자는 모두 할 수 있어요.");
        }
        return p;
    }

    private static boolean canEdit(TripPhotoRepository.Photo p, long userId, boolean manager) {
        return manager || (p.uploadedBy() != null && p.uploadedBy() == userId);
    }

    private void requireReady() {
        if (!photos.ready()) {
            throw ApiException.conflict(NOT_READY);
        }
    }

    private Map<Long, UserBrief> names(long teamId, List<TripPhotoRepository.Photo> list) {
        Set<Long> ids = new HashSet<>();
        list.forEach(p -> {
            if (p.uploadedBy() != null) {
                ids.add(p.uploadedBy());
            }
        });
        Map<Long, UserBrief> map = new java.util.HashMap<>(ids.isEmpty() ? Map.of() : team.users(teamId, ids));
        Set<Long> members = new HashSet<>();
        team.members(teamId).forEach(m -> members.add(m.id()));
        // 팀을 나간 사람은 이름 뒤에 표시해요
        map.replaceAll((id, u) -> members.contains(id) ? u : new UserBrief(u.id(), u.name() + " (나간 팀원)", u.avatarUrl()));
        return map;
    }

    private static Photo view(TripPhotoRepository.Photo p, Map<Long, UserBrief> names, long userId, boolean manager) {
        UserBrief u = p.uploadedBy() == null ? null : names.get(p.uploadedBy());
        return new Photo(p.id(), PHOTO_PREFIX + p.token(), p.takenOn(), p.takenAt(), p.caption(), p.uploadedBy(),
                u == null ? "알 수 없음" : u.name(), canEdit(p, userId, manager), p.createdAt());
    }

    private static String newToken() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            sb.append(String.format("%02x", x));
        }
        return sb.toString();
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }
}
