package com.orbit.template;

import java.util.List;

/** GET /api/templates 응답 모양 */
public final class TemplateDto {

    private TemplateDto() {
    }

    /** 템플릿 한 개 + 기본 보드 열 */
    public record Template(
            Long id,
            String code,
            String name,
            String description,
            int sortOrder,
            List<Column> columns,
            List<String> defaultMenus,
            List<String> starterCards) { // 팀을 만들면 할 일 칸에 들어 있는 카드 제목. 없으면 빈 목록
    }

    /** 템플릿의 기본 보드 열 한 개 */
    public record Column(
            Long id,
            String name,
            int position,
            boolean isDone) {
    }
}
