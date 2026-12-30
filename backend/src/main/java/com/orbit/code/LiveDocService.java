package com.orbit.code;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.TeamLookup;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.RealtimeRelay;

/**
 * 실시간 공동 편집 (Yjs) 중계.
 *
 * <h2>방식</h2>
 * 파일마다 "세션"이 있어요: 시작 내용(live_base) + 그 뒤에 들어온 Yjs 변경(code_live_updates).
 * <ul>
 *   <li>화면은 시작 내용을 정해진 방식(clientID 0)으로 넣고 변경을 순번대로 적용해요. 그래서 모두 같은 결과가 돼요</li>
 *   <li>두 사람이 동시에 쳐도 Yjs 가 양쪽 입력을 모두 살려서 합쳐요 (글자가 사라지지 않아요)</li>
 *   <li><b>순번은 DB 가 매겨요</b> (파일 행 잠금). 팀원마다 자기 PC 에서 서버를 켜고 공용 DB 에 붙어도 순번이 꼬이지 않아요.
 *       다른 서버에 붙은 사람에게는 RealtimeRelay(pg_notify)로 전달돼요</li>
 *   <li>저장은 화면이 글자 그대로 보내요. 세션 번호(rev)와 순번(seq)이 맞아야 받아요</li>
 *   <li>서버가 파일을 통째로 바꾸면(불러오기 등) 세션을 새로 시작해요(reset). 예전 세션 기준 변경·저장은 거절돼요(409)</li>
 * </ul>
 *
 * <h2>웹소켓 /topic/code/{docId} 로 가는 것</h2>
 * <pre>
 * {type:'y', rev, seq, data, clientId, userId, name, line, column}  변경 (data 가 크면 빼고 big:true → 화면이 따로 받아요)
 * {type:'saved', rev, seq, clientId}                                 이 순번까지 저장됐어요
 * {type:'reset', rev}                                                세션이 새로 시작됐어요 → 다시 받기
 * {type:'gone'}                                                      파일이 지워졌어요
 * </pre>
 */
@Service
public class LiveDocService {

    /** 한 번에 보내는 변경 최대 크기 (base64). 1MB 파일을 통째로 붙여 넣어도 들어가요 */
    static final int MAX_UPDATE = 1_500_000;
    /** 웹소켓·pg_notify 로 바로 실어 보낼 최대 크기. 넘으면 순번만 알리고 화면이 따로 받아요 */
    static final int INLINE_DATA = 5_000;
    /** 이만큼 쌓이면 화면에게 한 덩어리로 줄여 달라고 해요 */
    static final int COMPACT_AFTER = 300;
    /** 다 저장됐고 이만큼 조용하면, 다음에 열 때 세션을 저장된 내용으로 새로 시작해요 */
    static final Duration RESTART_IDLE = Duration.ofMinutes(10);
    /** 고친 사람 집계는 사람·파일마다 이 간격으로 한 번만 */
    private static final long AUTHOR_EVERY_MS = 10_000;

    private final CodeDocRepository docs;
    private final CodeService code;
    private final TeamLookup teams;
    private final RealtimeRelay relay;
    /** "docId:userId" → 마지막으로 고친 사람을 기록한 시각 */
    private final Map<String, Long> authorMarks = new ConcurrentHashMap<>();

    public LiveDocService(CodeDocRepository docs, CodeService code, TeamLookup teams, RealtimeRelay relay) {
        this.docs = docs;
        this.code = code;
        this.teams = teams;
        this.relay = relay;
    }

    /** 편집기를 열 때 */
    @Transactional
    public CodeDtos.LiveSnapshot snapshot(long docId, long userId) {
        code.requireDoc(docId, userId);
        // 파일 행을 잠근 뒤에 세션과 변경을 읽어요. 그사이 새 세션이 시작되면 섞여요
        CodeDocRepository.Doc d = lockExisting(docId);
        CodeDocRepository.Live live = docs.live(docId).orElseThrow(LiveDocService::gone);
        // 오래 조용했고 다 저장됐으면 쌓인 변경을 치우고 저장된 내용으로 새로 시작해요
        if (live.seq() > 0 && live.seq() == live.savedSeq()) {
            OffsetDateTime last = docs.lastUpdateAt(docId);
            if (last == null || last.isBefore(OffsetDateTime.now().minus(RESTART_IDLE))) {
                String rev = docs.restartLive(docId, live.rev()).orElse(null);
                if (rev != null) {
                    relay.toTopic(topic(docId), Map.of("type", "reset", "rev", rev));
                    live = docs.live(docId).orElseThrow(LiveDocService::gone);
                }
            }
        }
        List<CodeDtos.LiveUpdate> ups = docs.updates(docId, 0).stream()
                .map(u -> new CodeDtos.LiveUpdate(u.seq(), b64(u.data()))).toList();
        return new CodeDtos.LiveSnapshot(live.rev(), live.base(), live.seq(), live.savedSeq(), ups, code.item(d.id()),
                code.isProtected(d.repoId(), d.branch()));
    }

    /** 변경 하나 받기. 순번을 매기고 저장한 뒤 모두에게 보내요 */
    @Transactional
    public CodeDtos.AppendResponse append(long docId, long userId, CodeDtos.AppendRequest req) {
        if (req.data().length() > MAX_UPDATE) {
            throw new BusinessException(ErrorCode.CODE_FILE_TOO_LARGE, "한 번에 보내는 변경이 너무 커요.");
        }
        byte[] data = unb64(req.data());
        CodeDocRepository.Place place = docs.place(docId).orElseThrow(() -> new BusinessException(ErrorCode.CODE_FILE_NOT_FOUND));
        if (!teams.isMember(place.teamId(), userId)) {
            throw new BusinessException(ErrorCode.NOT_TEAM_MEMBER);
        }
        code.requireWritable(place.repoId(), place.branch());
        long seq = docs.nextSeq(docId, req.rev()).orElseThrow(() -> new BusinessException(ErrorCode.LIVE_STALE));
        docs.insertUpdate(docId, seq, data, userId);
        markAuthor(docId, userId);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", "y");
        out.put("rev", req.rev());
        out.put("seq", seq);
        if (req.data().length() <= INLINE_DATA) {
            out.put("data", req.data());
        } else {
            out.put("big", true);
        }
        out.put("clientId", req.clientId());
        out.put("userId", userId);
        out.put("name", teams.user(place.teamId(), userId).name());
        out.put("line", req.line());
        out.put("column", req.column());
        if (seq % COMPACT_AFTER == 0) {
            out.put("compact", true);
        }
        relay.toTopic(topic(docId), out);
        return new CodeDtos.AppendResponse(seq);
    }

    /** after 다음부터의 변경 (빠진 것을 채우거나 큰 변경을 받을 때) */
    @Transactional(readOnly = true)
    public List<CodeDtos.LiveUpdate> updatesAfter(long docId, long userId, String rev, long after) {
        code.requireDoc(docId, userId);
        CodeDocRepository.RevUpdates now = docs.updatesWithRev(docId, after).orElseThrow(LiveDocService::gone);
        if (!now.rev().equals(rev)) {
            throw new BusinessException(ErrorCode.LIVE_STALE);
        }
        return now.updates().stream().map(u -> new CodeDtos.LiveUpdate(u.seq(), b64(u.data()))).toList();
    }

    /** seq 까지 쌓인 변경을 화면이 만든 전체 상태 하나로 줄여요 */
    @Transactional
    public boolean compact(long docId, long userId, CodeDtos.CompactRequest req) {
        if (req.data().length() > MAX_UPDATE) {
            throw new BusinessException(ErrorCode.CODE_FILE_TOO_LARGE, "한 번에 보내는 변경이 너무 커요.");
        }
        code.requireDoc(docId, userId);
        CodeDocRepository.Doc d = lockExisting(docId);
        code.requireWritable(d.repoId(), d.branch());
        if (!d.liveRev().equals(req.rev()) || req.seq() > d.liveSeq() || req.seq() <= 0) {
            return false;
        }
        return docs.compact(docId, req.seq(), unb64(req.data()));
    }

    /** 내용 저장. 다른 사람 화면은 이 순번까지는 저장할 필요가 없어요 */
    @Transactional
    public CodeDtos.SaveResponse save(long docId, long userId, CodeDtos.SaveRequest req) {
        CodeService.checkSize(req.content());
        CodeDocRepository.Doc before = code.requireDoc(docId, userId);
        code.requireWritable(before.repoId(), before.branch());
        boolean saved = docs.save(docId, req.rev(), req.seq(), req.content(), userId);
        if (!saved) {
            docs.find(docId).filter(x -> !x.deleted()).orElseThrow(LiveDocService::gone);
            CodeDocRepository.Live live = docs.live(docId).orElseThrow(LiveDocService::gone);
            if (!live.rev().equals(req.rev())) {
                throw new BusinessException(ErrorCode.LIVE_STALE);
            }
            // 이미 더 새로운 것이 저장됐어요
            return new CodeDtos.SaveResponse(false, before.status(), before.conflict());
        }
        CodeDocRepository.Doc after = docs.find(docId).orElseThrow(LiveDocService::gone);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", "saved");
        out.put("rev", req.rev());
        out.put("seq", req.seq());
        out.put("clientId", req.clientId());
        relay.toTopic(topic(docId), out);
        if (!java.util.Objects.equals(before.status(), after.status()) || before.conflict() != after.conflict()) {
            code.filesChanged(new CodeService.Workspace(after.teamId(), after.repoId(), after.branch()));
        }
        return new CodeDtos.SaveResponse(true, after.status(), after.conflict());
    }

    /** 서버가 내용을 통째로 바꾼 뒤 (불러오기 등): 열어 둔 화면이 다시 받게 해요 */
    public void announceReset(long docId, String rev) {
        relay.toTopic(topic(docId), Map.of("type", "reset", "rev", rev));
    }

    /** 파일이 지워졌어요: 열어 둔 화면이 닫게 해요 */
    public void announceGone(long docId) {
        relay.toTopic(topic(docId), Map.of("type", "gone"));
    }

    /** 지금 보고 있는 파일·줄을 팀원에게 알려요 (저장하지 않아요) */
    public void presence(long teamId, long userId, CodeDtos.PresenceRequest req) {
        if (!teams.isMember(teamId, userId)) {
            throw new BusinessException(ErrorCode.NOT_TEAM_MEMBER);
        }
        TeamLookup.UserBrief me = teams.user(teamId, userId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", "presence");
        out.put("userId", userId);
        out.put("name", me.name());
        out.put("avatarUrl", me.avatarUrl());
        out.put("repoId", req.repoId());
        out.put("branch", req.branch());
        out.put("docId", req.docId());
        out.put("path", req.path());
        out.put("line", req.line());
        out.put("column", req.column());
        out.put("at", System.currentTimeMillis());
        relay.toTopic("/topic/teams/" + teamId + "/code", out);
    }

    static String topic(long docId) {
        return "/topic/code/" + docId;
    }

    private void markAuthor(long docId, long userId) {
        String key = docId + ":" + userId;
        long now = System.currentTimeMillis();
        Long last = authorMarks.get(key);
        if (last != null && now - last < AUTHOR_EVERY_MS) {
            // 집계는 건너뛰어도 기록은 있어야 해요. 그사이 커밋이 지웠거나, 앞의 저장이 되돌려졌을 수 있어요
            docs.ensureAuthor(docId, userId);
            return;
        }
        authorMarks.put(key, now);
        if (authorMarks.size() > 10_000) {
            authorMarks.clear();
        }
        docs.addAuthor(docId, userId);
    }

    private CodeDocRepository.Doc lockExisting(long docId) {
        return docs.lock(docId).filter(x -> !x.deleted()).orElseThrow(LiveDocService::gone);
    }

    private static BusinessException gone() {
        return new BusinessException(ErrorCode.CODE_FILE_NOT_FOUND);
    }

    private static String b64(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    private static byte[] unb64(String s) {
        try {
            return Base64.getDecoder().decode(s);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "변경 내용(base64)을 읽을 수 없어요.");
        }
    }
}
