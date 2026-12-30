package com.orbit.dm;

import java.time.OffsetDateTime;
import java.util.List;

/** 1:1 대화 요청·응답 모양. 화면은 방 번호를 몰라요 (항상 상대 회원 id) */
public final class DmDtos {

    private DmDtos() {
    }

    /**
     * ready 가 false 면 DB 에 표가 아직 없어서 1:1 이 꺼져 있어요.
     * count 는 물어본 프로젝트의 안 읽은 수 (프로젝트를 안 주면 0), others 는 그 밖의 프로젝트별 안 읽은 수
     */
    public record Unread(boolean ready, int count, List<DmRepository.TeamUnread> others) {
    }

    public record Peer(long id, String name) {
    }

    /** 목록 한 줄. status 는 상대가 이 프로젝트 팀원이 아니면 null */
    public record ThreadView(Peer peer, String status, String lastText, OffsetDateTime lastAt, boolean lastMine,
                             int unread, boolean canSend) {
    }

    /** 대화 하나의 정보. status 는 상대가 이 프로젝트 팀원이 아니면 null, peerReadId 는 상대가 어디까지 읽었는지 */
    public record Conversation(Peer peer, String status, boolean canSend, long peerReadId, int unread) {
    }

    /** kind: IMAGE | FILE. url 은 보는 사람마다 다른 서명 주소 */
    public record Attachment(String kind, String name, long size, String url) {
    }

    public record MessageView(long id, long senderId, String body, OffsetDateTime createdAt, Attachment file) {
    }

    public record SendForm(String body, String clientKey) {
    }

    public record ReadForm(Long messageId) {
    }

    // ── 실시간 /user/queue/dm (teamId: 어느 프로젝트의 대화인지) ──

    /** peer 는 받는 사람 기준의 상대. quiet 는 받는 사람이 방해 금지 시간 (보낸 사람 것은 항상 false) */
    public record MessageEvent(String type, long teamId, Peer peer, MessageView message, boolean quiet) {
    }

    public record ReadEvent(String type, long teamId, long peerId, long readerId, long messageId) {
    }

    /** 내 다른 탭에만 */
    public record HiddenEvent(String type, long teamId, long peerId) {
    }
}
