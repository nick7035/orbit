package com.orbit.community;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.orbit.cloud.CloudBundles;
import com.orbit.common.TeamLookup;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;
import com.orbit.notification.NotificationType;

/**
 * 받은 설정 파일이 거절되면 그 팀의 지금 팀원 모두에게 Orbit 종으로 알려요. 파일은 그대로 두고 알리기만 해요.
 * 거절이 커밋된 뒤에 트랜잭션 밖에서 불러요. 팀마다 따로 저장해서 한 팀이 실패해도 나머지는 가고,
 * 보내지 못해도 거절은 그대로라 오류를 던지지 않아요. 설계: docs/커뮤니티-알림-설계.md 5장
 */
@Component
public class SetupRejectionNotice {

    private static final Logger log = LoggerFactory.getLogger(SetupRejectionNotice.class);
    private static final int TITLE_MAX = 200;
    private static final String TITLE_HEAD = "발사한 설정이 거절됐어요: 「";
    private static final String TITLE_TAIL = "」";

    /** 알린 팀 수, 보내지 못한 팀 수, 읽지 못해 확인하지 못한 파일 수, 받은 팀을 찾는 것 자체가 실패했는지 */
    public record Sent(int notifiedTeams, int failedTeams, int unreadableFiles, boolean searchFailed) {
        static final Sent NONE = new Sent(0, 0, 0, false);
    }

    private final FollowRepository follows;
    private final CloudBundles bundles;
    private final TeamLookup teams;
    private final NotificationService notifications;

    public SetupRejectionNotice(FollowRepository follows, CloudBundles bundles, TeamLookup teams,
                                NotificationService notifications) {
        this.follows = follows;
        this.bundles = bundles;
        this.teams = teams;
        this.notifications = notifications;
    }

    Sent send(long recipeId, String setupName, String content, String reason) {
        CloudBundles.Search found;
        try {
            List<CloudBundles.Delivery> deliveries = follows.withFiles(recipeId).stream()
                    .map(f -> new CloudBundles.Delivery(f.teamId(), f.userId(), f.createdAt())).toList();
            // 발사할 때 넣은 파일과 같은 모양(줄바꿈 \n, UTF-8)으로 견줘요
            found = bundles.findReceived(deliveries, FollowFiles.lf(content));
        } catch (RuntimeException e) {
            log.error("거절한 설정의 파일을 받은 팀을 찾지 못했어요 (recipe {})", recipeId, e);
            return new Sent(0, 0, 0, true);
        }
        int notified = 0;
        int failed = 0;
        for (CloudBundles.Received file : found.files()) {
            try {
                Notice notice = Notice.of(NotificationType.FILE, file.teamId(), title(setupName))
                        .push("확인이 필요한 파일이 있어요")
                        .body(body(reason))
                        .link("/teams/" + file.teamId() + "/cloud?file=" + file.fileId());
                // from 을 쓰지 않아요: 운영자도 그 팀이면 받아야 해요
                if (!notifications.send(notice, teams.members(file.teamId()).stream()
                        .map(TeamLookup.UserBrief::id).toList()).isEmpty()) {
                    notified++;
                }
            } catch (RuntimeException e) {
                log.error("거절한 설정을 팀에 알리지 못했어요 (team {})", file.teamId(), e);
                failed++;
            }
        }
        return new Sent(notified, failed, found.unreadable(), false);
    }

    /** 이유가 문장 부호로 안 끝나면 마침표를 붙여서 뒤의 말과 붙어 읽히지 않게 해요 */
    static String body(String reason) {
        boolean ended = reason.endsWith(".") || reason.endsWith("!") || reason.endsWith("?");
        return "이유: " + reason + (ended ? "" : ".") + " 쓰지 말고 지워 주세요.";
    }

    /** 제목이 200자를 넘지 않게 이름을 코드 포인트로 잘라요 */
    static String title(String name) {
        int room = TITLE_MAX - TITLE_HEAD.length() - TITLE_TAIL.length();
        int end = 0;
        while (end < name.length()) {
            int next = end + Character.charCount(name.codePointAt(end));
            if (next > room) {
                break;
            }
            end = next;
        }
        return TITLE_HEAD + name.substring(0, end) + TITLE_TAIL;
    }
}
