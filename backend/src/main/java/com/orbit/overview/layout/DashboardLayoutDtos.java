package com.orbit.overview.layout;

import tools.jackson.databind.JsonNode;

/** 대시보드 배치 응답 */
public final class DashboardLayoutDtos {

    private DashboardLayoutDtos() {
    }

    /** available 이 false 면 DB 에 칸이 없어서 화면이 브라우저에만 저장해요 */
    public record Loaded(boolean available, JsonNode layout, int version) {
    }

    /** conflict 면 저장하지 않았고, layout·version 은 서버에 있는 지금 것이에요 */
    public record Saved(boolean available, boolean conflict, JsonNode layout, int version) {
    }
}
