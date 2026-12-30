package com.orbit.cloud;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.cloud.dto.DocumentDtos.CreateDocumentRequest;
import com.orbit.cloud.dto.DocumentDtos.DocumentPage;
import com.orbit.cloud.dto.DocumentDtos.DocumentText;
import com.orbit.cloud.dto.DocumentDtos.SaveDocumentRequest;
import com.orbit.cloud.dto.DocumentDtos.SavedDocument;
import com.orbit.common.auth.CurrentUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "문서", description = "개인 공간의 .md 파일을 앱에서 쓰고 고쳐요. 이름 바꾸기 · 옮기기 · 휴지통 · 즐겨찾기 변경은 클라우드 API 를 그대로 써요")
@RestController
@RequestMapping("/api")
public class DocumentController {

    private final DocumentService documents;
    private final CurrentUser me;

    public DocumentController(DocumentService documents, CurrentUser me) {
        this.documents = documents;
        this.me = me;
    }

    @Operation(summary = "문서 목록", description = "모든 폴더의 .md 를 최근에 고친 순으로 50개씩. 휴지통은 빼요. favorite=true 면 q · before 없이 내 즐겨찾기를 별을 누른 최근 순으로 전부 줘요. 개인 공간이 아니면 403 DOCS_PERSONAL_ONLY")
    @GetMapping("/teams/{teamId}/documents")
    public DocumentPage list(@PathVariable long teamId, @RequestParam(required = false) String q,
                             @RequestParam(required = false) String before,
                             @RequestParam(defaultValue = "false") boolean favorite) {
        return documents.list(teamId, me.id(), q, before, favorite);
    }

    @Operation(summary = "새 문서", description = "기본은 문서 폴더예요. text 를 주면 첫 버전으로 남겨요. 512KB 초과는 413 DOC_TOO_LARGE. 같은 이름이 있으면 '제목 (2).md' 처럼 비어 있는 이름을 써요")
    @PostMapping("/teams/{teamId}/documents")
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentText create(@PathVariable long teamId, @Valid @RequestBody CreateDocumentRequest req) {
        return documents.create(teamId, me.id(), req.folderId(), req.name(), req.toRoot(), req.text());
    }

    @Operation(summary = "문서 읽기", description = "versionId 를 주면 그 버전의 글을 보기 전용으로 줘요")
    @GetMapping("/files/{fileId}/text")
    public ResponseEntity<DocumentText> read(@PathVariable long fileId,
                                             @RequestParam(required = false) Long versionId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(documents.read(fileId, me.id(), versionId));
    }

    @Operation(summary = "문서 저장", description = """
            이어서 쓴 30분은 버전 하나로 묶어요. 같은 내용을 다시 보내면 그대로 성공이에요.
            409 DOC_CHANGED 다른 곳에서 고침(지금 글과 hash 는 문서 읽기로), 409 DOC_TRASHED 휴지통에 있음,
            413 DOC_TOO_LARGE 512KB 넘음, 503 DOC_BUSY 잠시 뒤 다시""")
    @PutMapping("/files/{fileId}/text")
    public SavedDocument save(@PathVariable long fileId, @Valid @RequestBody SaveDocumentRequest req) {
        return documents.save(fileId, me.id(), req.text(), req.baseHash(), req.newVersion());
    }
}
