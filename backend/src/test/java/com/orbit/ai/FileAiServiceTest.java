package com.orbit.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;

import com.orbit.cloud.CloudFileUploaded;
import com.orbit.cloud.FileAiReader;
import com.orbit.cloud.dto.CloudDtos.FileAi;
import com.orbit.cloud.storage.StorageService;
import com.orbit.common.ApiException;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.team.TeamAccess;
import com.orbit.team.TeamMember;

import tools.jackson.databind.json.JsonMapper;

/** 자료 자동 요약 규칙 확인 (DB·AI 서버 없이 돌아가요) */
class FileAiServiceTest {

    static final long TEAM = 1L, FILE = 7L, VERSION = 70L, ME = 10L;

    FileAiRepository repo;
    FileAiReader reader;
    TeamAccess teamAccess;
    StorageService storage;
    AiClient aiClient;
    RealtimeRelay realtime;
    FileAiQueue queue;
    FileAiService service;

    @BeforeEach
    void setUp() {
        repo = mock(FileAiRepository.class);
        reader = mock(FileAiReader.class);
        teamAccess = mock(TeamAccess.class);
        storage = mock(StorageService.class);
        aiClient = mock(AiClient.class);
        realtime = mock(RealtimeRelay.class);
        queue = mock(FileAiQueue.class);
        service = new FileAiService(repo, reader, teamAccess, storage, aiClient, realtime, queue,
                JsonMapper.builder().build(), true);
        when(repo.enabled(TEAM)).thenReturn(true);
        when(reader.schemaReady()).thenReturn(true);
        when(reader.read(FILE)).thenReturn(FileAi.NONE);
        when(repo.teamTags(eq(TEAM), anyInt())).thenReturn(List.of("발표"));
    }

    static FileAiRepository.Job job(String name, String status, int attempts) {
        return new FileAiRepository.Job(FILE, TEAM, name, VERSION, "2026/11/key", 1000, status, attempts, null, false);
    }

    // ── 요약할지 판단 ──

    @Test
    void 지원하는_형식만_요약하고_큰_파일은_건너뛴다() {
        assertThat(FileAiService.skipReason("중간발표.PDF", 1000)).isNull();
        assertThat(FileAiService.skipReason("계획서.HWPX", 10)).isNull();
        for (String ok : List.of("a.docx", "a.pptx", "a.xlsx", "a.txt", "a.md", "a.csv", "a.tsv")) {
            assertThat(FileAiService.skipReason(ok, 10)).as(ok).isNull();
        }
        for (String no : List.of("main.java", "a.json", "a.yml", "a.log", "a.css", "a.sh", "a.sql", "a.html", "a.py")) {
            assertThat(FileAiService.skipReason(no, 10)).as(no).isEqualTo(FileAiService.UNSUPPORTED);
        }
        assertThat(FileAiService.skipReason("사진.png", 10)).isEqualTo(FileAiService.UNSUPPORTED);
        assertThat(FileAiService.skipReason("보고서.hwp", 10)).isEqualTo(FileAiService.UNSUPPORTED);
        assertThat(FileAiService.skipReason("README", 10)).isEqualTo(FileAiService.UNSUPPORTED);
        assertThat(FileAiService.skipReason("big.pdf", FileAiService.MAX_BYTES + 1)).isEqualTo(FileAiService.TOO_BIG);
    }

    // ── 업로드 ──

    @Test
    void 업로드하면_요약_대기로_표시하고_대기열에_넣는다() {
        service.onUploaded(new CloudFileUploaded(TEAM, FILE, VERSION, "기획서.docx", 1000));

        verify(repo).markPending(FILE);
        verify(queue).submit(eq(FILE), any());
    }

    @Test
    void 팀_설정이_꺼져_있으면_업로드해도_요약하지_않는다() {
        when(repo.enabled(TEAM)).thenReturn(false);

        service.onUploaded(new CloudFileUploaded(TEAM, FILE, VERSION, "기획서.docx", 1000));

        verify(repo, never()).markPending(anyLong());
        verify(queue, never()).submit(anyLong(), any());
    }

    @Test
    void 요약하지_않는_형식은_AI_를_부르지_않고_SKIPPED() {
        service.onUploaded(new CloudFileUploaded(TEAM, FILE, VERSION, "시연.mp4", 1000));

        verify(repo).saveSkipped(FILE, VERSION, FileAiService.UNSUPPORTED);
        verify(repo, never()).markPending(anyLong());
    }

    @Test
    void 요약_표시에_실패해도_업로드는_실패하지_않는다() {
        when(repo.enabled(TEAM)).thenThrow(new RuntimeException("DB 오류"));

        assertThatCode(() -> service.onUploaded(new CloudFileUploaded(TEAM, FILE, VERSION, "a.md", 10)))
                .doesNotThrowAnyException();
    }

    // ── DB 에 V21 칸이 없을 때 (머지 전 공용 DB) ──

    @Test
    void 칸이_없는_DB_에서는_업로드해도_SQL_을_실행하지_않는다() {
        when(reader.schemaReady()).thenReturn(false);

        service.onUploaded(new CloudFileUploaded(TEAM, FILE, VERSION, "기획서.docx", 1000));

        // 업로드 트랜잭션 안에서 SQL 이 실패하면 업로드까지 실패하니까, 아예 부르지 않아야 해요
        verify(repo, never()).enabled(anyLong());
        verify(repo, never()).markPending(anyLong());
        verify(repo, never()).saveSkipped(anyLong(), anyLong(), any());
    }

    @Test
    void 칸이_없는_DB_에서는_요약_요청과_대기열_확인을_쉰다() {
        when(reader.schemaReady()).thenReturn(false);

        assertThatThrownBy(() -> service.request(FILE, ME))
                .extracting("errorCode").isEqualTo(ErrorCode.AI_FILE_SUMMARY_NOT_READY);
        service.sweep();
        service.process(FILE);

        verify(repo, never()).resetStuck(anyInt());
        verify(repo, never()).findJob(anyLong());
    }

    // ── 처리 ──

    private void ready(String name) {
        when(repo.findJob(FILE)).thenReturn(Optional.of(job(name, "PENDING", 0)));
        when(storage.load("2026/11/key")).thenReturn(new ByteArrayResource(new byte[] {1}));
        when(repo.claim(any())).thenReturn(true);
    }

    @Test
    void 요약이_나오면_세_줄과_태그를_저장하고_알린다() {
        ready("회의록.md");
        when(aiClient.summarizeFile(eq("회의록.md"), any(Resource.class), eq(List.of("발표"))))
                .thenReturn(new AiDtos.AiFileResult("DONE", List.of(" 첫째 ", "", "둘째", "셋째", "넷째"),
                        List.of("회의록", " 발표 ", "회의록", ""), null, true, "claude-haiku-5-5"));

        service.process(FILE);

        verify(repo).saveDone(job("회의록.md", "PENDING", 0), "첫째\n둘째\n셋째", "[\"회의록\",\"발표\"]",
                "claude-haiku-5-5", "내용이 길어서 앞부분만 읽고 요약했어요");
        verify(realtime).toTopic(eq("/topic/teams/1/cloud"), any(AiDtos.FileAiEvent.class));
    }

    @Test
    void AI_가_건너뛰라고_하면_그_이유를_저장한다() {
        ready("scan.pdf");
        when(aiClient.summarizeFile(anyString(), any(), any()))
                .thenReturn(new AiDtos.AiFileResult("SKIPPED", List.of(), List.of(), "암호가 걸린 PDF 라 요약하지 않았어요",
                        false, null));

        service.process(FILE);

        verify(repo).saveSkipped(job("scan.pdf", "PENDING", 0), "암호가 걸린 PDF 라 요약하지 않았어요");
        verify(repo, never()).saveDone(any(), any(), any(), any(), any());
    }

    @Test
    void 내_디스크에_없는_파일은_건너뛰고_다른_서버에_맡긴다() {
        when(repo.findJob(FILE)).thenReturn(Optional.of(job("a.md", "PENDING", 0)));
        when(storage.load(anyString())).thenThrow(ApiException.notFound("파일 내용"));

        service.process(FILE);

        verify(repo, never()).claim(any());
        verify(aiClient, never()).summarizeFile(any(), any(), any());
        verify(repo).postpone(job("a.md", "PENDING", 0), FileAiService.FILE_MISSING, FileAiService.FILE_WAIT); // 줄 뒤로 보내요
        verify(realtime, never()).toTopic(anyString(), any()); // 아직 실패는 아니라서 알리지 않아요
    }

    @Test
    void 오래_아무_서버도_못_읽어_실패가_되면_화면에_알린다() {
        when(repo.findJob(FILE)).thenReturn(Optional.of(job("a.md", "PENDING", 0)));
        when(storage.load(anyString())).thenThrow(ApiException.notFound("파일 내용"));
        when(repo.postpone(job("a.md", "PENDING", 0), FileAiService.FILE_MISSING, FileAiService.FILE_WAIT)).thenReturn(true);

        service.process(FILE);

        verify(realtime).toTopic(eq("/topic/teams/" + TEAM + "/cloud"), any());
    }

    @Test
    void 대기_중인데_요약하지_않게_된_형식은_파일을_보내지_않고_SKIPPED() {
        when(repo.findJob(FILE)).thenReturn(Optional.of(job("main.java", "PENDING", 0)));

        service.process(FILE);

        verify(repo).saveSkipped(job("main.java", "PENDING", 0), FileAiService.UNSUPPORTED);
        verify(storage, never()).load(anyString());
        verify(repo, never()).claim(any());
        verify(aiClient, never()).summarizeFile(any(), any(), any());
    }

    @Test
    void 휴지통에_있는_대기_파일은_손대지_않는다() {
        when(repo.findJob(FILE)).thenReturn(Optional.of(new FileAiRepository.Job(FILE, TEAM, "a.md", VERSION, "k",
                10, "PENDING", 0, null, true)));

        service.process(FILE);

        verify(storage, never()).load(anyString());
        verify(repo, never()).claim(any());
        verify(repo, never()).clearStatus(anyLong());
    }

    @Test
    void 다른_서버가_먼저_가져갔으면_AI_를_부르지_않는다() {
        ready("a.md");
        when(repo.claim(any())).thenReturn(false);

        service.process(FILE);

        verify(aiClient, never()).summarizeFile(any(), any(), any());
    }

    @Test
    void 대기가_아니면_처리하지_않는다() {
        when(repo.findJob(FILE)).thenReturn(Optional.of(job("a.md", "DONE", 1)));

        service.process(FILE);

        verify(repo, never()).claim(any());
    }

    @Test
    void AI_서버가_꺼져_있으면_나중에_다시_시도하고_세_번째에는_실패로() {
        ready("a.md");
        when(aiClient.summarizeFile(anyString(), any(), any()))
                .thenThrow(new BusinessException(ErrorCode.AI_SERVER_UNAVAILABLE));

        service.process(FILE);
        verify(repo).retryLater(job("a.md", "PENDING", 0), ErrorCode.AI_SERVER_UNAVAILABLE.message());
        verify(repo, never()).saveFailed(any(), any());

        when(repo.findJob(FILE)).thenReturn(Optional.of(job("a.md", "PENDING", 2)));
        service.process(FILE);
        verify(repo).saveFailed(job("a.md", "PENDING", 2), ErrorCode.AI_SERVER_UNAVAILABLE.message());
    }

    @Test
    void 처리_차례에_팀_설정이_꺼져_있으면_대기를_없앤다() {
        when(repo.findJob(FILE)).thenReturn(Optional.of(job("a.md", "PENDING", 0)));
        when(repo.enabled(TEAM)).thenReturn(false);

        service.process(FILE);

        verify(repo).clearStatus(FILE);
        verify(aiClient, never()).summarizeFile(any(), any(), any());
    }

    // ── 다시 요약 버튼 ──

    @Test
    void 예전_파일도_버튼으로_요약을_요청할_수_있다() {
        when(repo.findJobForUpdate(FILE)).thenReturn(Optional.of(job("a.md", null, 0)));

        service.request(FILE, ME);

        verify(teamAccess).requireMember(TEAM, ME);
        verify(repo).markPending(FILE);
        verify(queue).submit(eq(FILE), any());
    }

    @Test
    void 요약_중이거나_방금_요약했으면_다시_요청할_수_없다() {
        when(repo.findJobForUpdate(FILE)).thenReturn(Optional.of(job("a.md", "RUNNING", 1)));
        assertThatThrownBy(() -> service.request(FILE, ME))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.AI_FILE_SUMMARY_BUSY);

        when(repo.findJobForUpdate(FILE)).thenReturn(Optional.of(new FileAiRepository.Job(FILE, TEAM, "a.md", VERSION, "k",
                10, "DONE", 1, OffsetDateTime.now().minusSeconds(10), false)));
        assertThatThrownBy(() -> service.request(FILE, ME))
                .extracting("errorCode").isEqualTo(ErrorCode.AI_FILE_SUMMARY_TOO_SOON);
    }

    @Test
    void 팀_설정이_꺼져_있거나_휴지통에_있으면_요청할_수_없다() {
        when(repo.findJobForUpdate(FILE)).thenReturn(Optional.of(job("a.md", null, 0)));
        when(repo.enabled(TEAM)).thenReturn(false);
        assertThatThrownBy(() -> service.request(FILE, ME))
                .extracting("errorCode").isEqualTo(ErrorCode.AI_FILE_SUMMARY_OFF);

        when(repo.findJobForUpdate(FILE)).thenReturn(Optional.of(new FileAiRepository.Job(FILE, TEAM, "a.md", VERSION, "k",
                10, null, 0, null, true)));
        assertThatThrownBy(() -> service.request(FILE, ME))
                .extracting("errorCode").isEqualTo(ErrorCode.AI_FILE_TRASHED);
    }

    @Test
    void 요약_요청은_파일_행을_잠그고_검사한다() {
        when(repo.findJobForUpdate(FILE)).thenReturn(Optional.of(job("a.md", null, 0)));

        service.request(FILE, ME);

        verify(repo).findJobForUpdate(FILE);
        verify(repo, never()).findJob(anyLong());
    }

    // ── 팀 설정 ──

    @Test
    void 팀장만_끌_수_있고_끄면_대기를_없앤다() {
        AiDtos.AiSettings s = service.updateSettings(TEAM, ME, new AiDtos.AiSettingsRequest(false));

        verify(teamAccess).lockLeader(TEAM, ME);
        verify(repo).setEnabled(TEAM, false);
        verify(repo).clearPending(TEAM);
        assertThat(s.fileSummary()).isFalse();
    }

    @Test
    void 설정_보기는_팀원_누구나_수정은_팀장만_표시() {
        TeamMember member = mock(TeamMember.class);
        when(member.isLeader()).thenReturn(false);
        when(teamAccess.requireMember(TEAM, ME)).thenReturn(member);

        AiDtos.AiSettings s = service.settings(TEAM, ME);

        assertThat(s.fileSummary()).isTrue();
        assertThat(s.canEdit()).isFalse();
    }
}
