package com.orbit.team;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.cloud.preview.DocumentPreviewService;
import com.orbit.cloud.storage.StorageService;
import com.orbit.common.AfterCommit;
import com.orbit.common.auth.ActiveUsers;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.template.StarterCards;
import com.orbit.template.Templates;

/**
 * 팀 만들기·내 팀 목록·팀 정보 수정 (B 담당).
 * 권한 확인은 C 가 만든 {@link TeamAccess} 를 그대로 불러 써요. (팀원·권한 관리 자체는 C 의 TeamMemberService)
 */
@Service
public class TeamService {

    private static final int MAX_SLUG_TRIES = 5;

    private final TeamRepository teamRepository;
    private final TeamAccess teamAccess;

    private final TeamMenuRepository menuRepository;

    private final StorageService storage;
    private final DocumentPreviewService previews;
    private final ActiveUsers activeUsers;

    public TeamService(TeamRepository teamRepository, TeamAccess teamAccess, TeamMenuRepository menuRepository,
                       StorageService storage, DocumentPreviewService previews, ActiveUsers activeUsers) {
        this.activeUsers = activeUsers;
        this.storage = storage;
        this.previews = previews;
        this.teamRepository = teamRepository;
        this.teamAccess = teamAccess;
        this.menuRepository = menuRepository;
    }

    /**
     * 템플릿으로 팀 만들기. 아래가 한 번에(트랜잭션) 들어가요. 하나라도 실패하면 전부 취소돼요.
     *  1) teams 에 팀 한 행
     *  2) team_members 에 만든 사람을 LEADER 로
     *  3) task_columns 에 템플릿의 기본 보드 칸 복사 → 할 일 보드(D)에 바로 칸이 보여요
     *  4) teams.features 에 사이드바 메뉴 저장 (고르지 않았으면 템플릿 기본값)
     */
    @Transactional
    public TeamDto.Detail create(TeamDto.CreateRequest req, Long userId) {
        return toDetail(insert(req, userId, false), TeamMember.LEADER);
    }

    /**
     * 새 팀 만들기 화면: 팀을 만들고 템플릿의 시작 할 일({@link StarterCards})도 할 일 칸에 넣어요.
     * 다른 기능이 안에서 만드는 팀(외주 크루, 개인 공간)에는 넣지 않아요
     */
    @Transactional
    public TeamDto.Detail createWithStarter(TeamDto.CreateRequest req, Long userId) {
        Long teamId = insert(req, userId, false);
        teamRepository.insertStarterCards(teamId, StarterCards.of(req.template()));
        return toDetail(teamId, TeamMember.LEADER);
    }

    /**
     * 개인 공간 팀 만들기. {@link PersonalSpaces} 만 불러요 (사람 잠금을 잡은 뒤).
     * 처음부터 personal = true 로 넣어서 첫 응답부터 개인 공간이에요. 만든 팀 id 를 돌려줘요
     */
    @Transactional
    Long createPersonal(TeamDto.CreateRequest req, Long userId) {
        return insert(req, userId, true);
    }

    private Long insert(TeamDto.CreateRequest req, Long userId, boolean personal) {
        if (Templates.retired(req.template())) {
            throw new BusinessException(ErrorCode.TEMPLATE_NOT_FOUND, "새 팀에는 더 이상 쓰지 않는 템플릿이에요: " + req.template());
        }
        if (!teamRepository.templateExists(req.template())) {
            throw new BusinessException(ErrorCode.TEMPLATE_NOT_FOUND, "없는 템플릿이에요: " + req.template());
        }
        if (!teamRepository.userExists(userId)) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        activeUsers.lock(userId); // 방금 탈퇴한 사람의 팀이 남지 않게

        List<String> menus = req.menus() != null ? req.menus()
                : menuRepository.findTemplateDefaultMenus(req.template());
        String menuKind = TeamMenus.kindOf(req.template(), personal);
        TeamMenus.validateKeys(menus, menuKind);

        String slug = TeamSlug.normalize(req.slug()).isEmpty() ? newDefaultSlug() : freeSlug(req.slug());

        Long teamId;
        try {
            teamId = personal ? teamRepository.insertPersonalTeam(req, userId, slug)
                    : teamRepository.insertTeam(req, userId, slug);
        } catch (DuplicateKeyException e) {
            // 확인하는 사이에 다른 팀이 같은 주소를 가져간 경우
            throw new BusinessException(ErrorCode.TEAM_SLUG_TAKEN);
        }
        menuRepository.saveTeamMenus(teamId, TeamMenus.fromEnabled(menus, menuKind));
        teamRepository.insertMember(teamId, userId, TeamMember.LEADER);
        teamRepository.copyTemplateColumns(teamId, req.template());
        return teamId;
    }

    /** 내가 속한 팀 목록 */
    @Transactional(readOnly = true)
    public List<TeamDto.MyTeam> list(Long userId) {
        return teamRepository.findByMember(userId);
    }

    /** 팀 하나 보기 (팀원만) */
    @Transactional(readOnly = true)
    public TeamDto.Detail detail(Long teamId, Long userId) {
        TeamMember me = teamAccess.requireMember(teamId, userId);
        return toDetail(teamId, me.getRole());
    }

    /** 보관 / 다시 꺼내기 (팀장만). 지우지 않아요. 개인 공간은 보관할 수 없어요 */
    @Transactional
    public void setArchived(Long teamId, Long userId, boolean archived) {
        teamAccess.lockLeader(teamId, userId);
        if (archived && teamRepository.isPersonal(teamId)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "개인 공간은 보관할 수 없어요");
        }
        teamRepository.setArchived(teamId, archived);
    }

    /** 팀 정보 수정 (리더만) */
    @Transactional
    public TeamDto.Detail update(Long teamId, Long userId, TeamDto.UpdateRequest req) {
        teamAccess.lockLeader(teamId, userId);
        teamRepository.updateTeam(teamId, req);
        return toDetail(teamId, TeamMember.LEADER);
    }

    /** 가입 주소를 쓸 수 있는지 (입력하는 동안 화면이 물어봐요) */
    @Transactional(readOnly = true)
    public TeamDto.SlugCheck checkSlug(String slug) {
        try {
            freeSlug(slug);
            return new TeamDto.SlugCheck(true, null);
        } catch (BusinessException e) {
            return new TeamDto.SlugCheck(false, e.getMessage());
        }
    }

    /** 가입 주소 바꾸기 (리더만). 지금 주소와 같으면 그대로 성공 */
    @Transactional
    public TeamDto.SlugResponse changeSlug(Long teamId, Long userId, String slug) {
        // 개인 공간에는 가입 주소가 없어요 (없는 팀과 같은 404)
        if (teamRepository.isPersonal(teamId)) {
            throw new BusinessException(ErrorCode.TEAM_NOT_FOUND);
        }
        teamAccess.lockLeader(teamId, userId);
        String value = TeamSlug.validate(slug);
        if (value.equals(teamRepository.findSlug(teamId))) {
            return new TeamDto.SlugResponse(value);
        }
        try {
            teamRepository.updateSlug(teamId, freeSlug(value));
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.TEAM_SLUG_TAKEN);
        }
        return new TeamDto.SlugResponse(value);
    }

    /**
     * 팀 삭제 (리더만, 다른 팀원이 없을 때만). 팀원이 남아 있으면 모두의 자료가 한 번에 사라져서 막고, 대신 보관하게 해요.
     * 보드 칸·카드도 같이 지워져요. 저장된 파일 내용은 commit 뒤에 지워요
     */
    @Transactional
    public void delete(Long teamId, Long userId) {
        // 잠금 순서: 팀원 행(user id 순) → 팀 행 → 할 일 행(삭제할 때). 팀장인지는 잠근 값으로 확인해요
        teamAccess.requireTeam(teamId);
        String role = teamRepository.lockMembers(teamId).get(userId);
        if (role == null) {
            teamAccess.requireTeam(teamId); // 기다리는 사이 팀이 지워졌으면 "없는 팀"
            throw new BusinessException(ErrorCode.NOT_TEAM_MEMBER);
        }
        if (!TeamMember.LEADER.equals(role)) {
            throw new BusinessException(ErrorCode.LEADER_ONLY);
        }
        // 개인 공간은 한 사람에 하나라 지우지 않아요 (안의 마일스톤 · 카드가 다 사라져요)
        if (teamRepository.isPersonal(teamId)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "개인 공간은 지울 수 없어요");
        }
        teamRepository.lockTeam(teamId); // 이 뒤로는 새 팀원이 들어오지 못해요
        if (teamRepository.lockMembers(teamId).size() > 1) {
            throw new BusinessException(ErrorCode.TEAM_HAS_MEMBERS);
        }
        erase(teamId);
    }

    /** 회원 탈퇴: 혼자 쓰던 팀을 지워요 (개인 공간도). 그사이 다른 팀원이 들어왔으면 거절해요 */
    @Transactional
    public void deleteAlone(Long teamId, Long userId) {
        teamRepository.lockMembers(teamId);
        teamRepository.lockTeam(teamId); // 이 뒤로는 새 팀원이 들어오지 못해요
        if (!teamRepository.lockMembers(teamId).keySet().equals(Set.of(userId))) {
            throw new BusinessException(ErrorCode.ACCOUNT_LEAVE_BLOCKED,
                    "방금 팀원이 바뀐 팀이 있어요. 다시 확인해 주세요");
        }
        erase(teamId);
    }

    /** 팀 행을 잠근 뒤에 불러요 */
    private void erase(Long teamId) {
        teamRepository.lockCloud(teamId);
        // 파일 내용(file_blobs)은 FK 가 없어 같이 지워지지 않아요. 가리키는 행이 사라지기 전에 위치를 모아요
        List<String> keys = new ArrayList<>(teamRepository.storageKeys(teamId));
        List<Long> fileIds = teamRepository.fileIds(teamId);
        if (!fileIds.isEmpty()) {
            keys.addAll(previews.storageKeysOfFiles(fileIds.toArray(Long[]::new)));
        }
        teamRepository.deleteTeam(teamId);
        AfterCommit.run(() -> keys.forEach(storage::deleteQuietly));
    }

    /** 규칙에 맞고 아무도 안 쓰는 주소 */
    private String freeSlug(String slug) {
        String value = TeamSlug.validate(slug);
        if (teamRepository.slugExists(value)) {
            throw new BusinessException(ErrorCode.TEAM_SLUG_TAKEN);
        }
        return value;
    }

    private String newDefaultSlug() {
        for (int i = 0; i < MAX_SLUG_TRIES; i++) {
            String slug = TeamSlug.randomDefault();
            if (!teamRepository.slugExists(slug)) {
                return slug;
            }
        }
        throw new IllegalStateException("팀 주소를 만들지 못했어요");
    }

    private TeamDto.Detail toDetail(Long teamId, String myRole) {
        TeamDto.TeamRow team = teamRepository.findTeam(teamId).stream().findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_NOT_FOUND));
        return new TeamDto.Detail(team, teamRepository.findMembers(teamId), teamRepository.findColumns(teamId), myRole);
    }
}
