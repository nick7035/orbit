package com.orbit.community;

import java.time.LocalDate;
import java.util.List;

/** 발사(따라 만들기) API 에서 주고받는 모양. 이메일 · 실명 · 회원 번호는 담지 않아요 */
public final class FollowDtos {

    private FollowDtos() {
    }

    /** 카드를 넣을 수 있는 팀 하나 */
    public record TeamOption(long teamId, String name) {
    }

    /** 마일스톤 기간 */
    public record Period(LocalDate from, LocalDate to, int days) {
    }

    public record Card(String title, List<String> items, boolean setupItem) {
    }

    /**
     * GET 미리보기. setupItem은 마지막 항목이 설정 확인인지 알려 줘요.
     * personal 은 내 개인 공간 (없으면 null = 처음 발사하면 새로 생겨요)
     */
    public record Preview(Card card, Period period, TeamOption personal,
                          List<TeamOption> teams, int remainingToday, String folderName, List<FileItem> files,
                          List<SkippedSetup> skippedSetups, int skippedPrompts, List<Existing> existing) {
    }

    public record Existing(long teamId, long lastId, Cards cards, Files files) {
    }

    public record Cards(long milestoneId, Long taskId, LocalDate date, boolean mine) {
    }

    public record Files(long folderId, LocalDate date, boolean mine) {
    }

    /** 클라우드에 들어갈 파일 하나. caution: AI 가 그대로 따르는 종류(규칙 파일 · 서브에이전트) */
    public record FileItem(String name, boolean caution) {
    }

    /** 파일로 못 넣는 설정. reason: REVIEW(확인 전 · 거절) | SECRET(비밀 키) | HIDDEN(숨긴 글자) */
    public record SkippedSetup(String name, String reason) {
    }

    /** 시작 묶음의 파일 하나. kind: START | PROMPTS | SETUP */
    public record StartFile(String kind, String name, String text, boolean caution) {
    }

    /** "AI로 바로 시작" 묶음. 로그인하지 않아도 보이는 내용만 담아요 */
    public record StartBundle(long recipeId, String title, String folderName, String url, List<StartFile> files,
                              List<SkippedSetup> skippedSetups, int skippedPrompts) {
    }

    /** 클라우드 폴더가 어느 설계도로 생겼는지. 모르거나 숨긴 설계도면 null. 누가 발사했는지는 담지 않아요 */
    public record FolderRecipe(Long recipeId) {
    }

    /** POST 요청. teamId 가 없으면 개인 공간. cards · files 는 없으면 켜진 것으로 봐요 */
    public record FollowForm(Long teamId, Boolean cards, Boolean files, Long after) {
    }

    /**
     * POST 결과. personalCreated: 이번에 개인 공간이 새로 생겼는지.
     * 카드를 안 골랐으면 milestoneId와 taskId는 null, 파일을 안 골랐으면 folderId 는 null
     */
    public record Result(long teamId, String teamName, Long milestoneId, Long taskId, int taskCount, boolean personalCreated,
                         Long folderId, int fileCount) {
    }
}
