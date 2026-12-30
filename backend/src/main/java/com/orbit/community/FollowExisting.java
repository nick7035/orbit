package com.orbit.community;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.orbit.community.FollowDtos.Cards;
import com.orbit.community.FollowDtos.Existing;
import com.orbit.community.FollowDtos.Files;
import com.orbit.community.FollowRepository.History;

final class FollowExisting {

    private FollowExisting() {
    }

    /** id 가 큰 기록부터 읽어 팀마다 아직 있는 카드와 파일을 따로 골라요. */
    static List<Existing> merge(long userId, List<History> history, Map<Long, Long> milestones,
                                Map<Long, Long> folders, Map<Long, Long> soleTasks) {
        Map<Long, Existing> teams = new LinkedHashMap<>();
        for (History row : history) {
            long team = row.teamId();
            Existing latest = teams.get(team);
            Cards cards = latest == null ? null : latest.cards();
            Files files = latest == null ? null : latest.files();
            boolean addCards = cards == null && row.milestoneId() != null
                    && Long.valueOf(team).equals(milestones.get(row.milestoneId()));
            boolean addFiles = files == null && row.folderId() != null
                    && Long.valueOf(team).equals(folders.get(row.folderId()));
            if (!addCards && !addFiles) {
                continue;
            }
            LocalDate date = row.createdAt().atZone(FollowService.SEOUL).toLocalDate();
            boolean mine = row.userId() == userId;
            teams.put(team, new Existing(team, latest == null ? row.id() : latest.lastId(),
                    addCards ? new Cards(row.milestoneId(), soleTasks.get(row.milestoneId()), date, mine) : cards,
                    addFiles ? new Files(row.folderId(), date, mine) : files));
        }
        return List.copyOf(teams.values());
    }

    static boolean overlaps(Existing existing, boolean cards, boolean files) {
        return (cards && existing.cards() != null) || (files && existing.files() != null);
    }

    static String milestoneTitle(String title, List<String> titles) {
        var used = new HashSet<>(titles);
        String candidate = FollowCards.cut(title, 100);
        for (int n = 2; used.contains(candidate); n++) {
            String suffix = " (" + n + ")";
            candidate = FollowCards.cut(title, 100 - suffix.length()).stripTrailing() + suffix;
        }
        return candidate;
    }
}
