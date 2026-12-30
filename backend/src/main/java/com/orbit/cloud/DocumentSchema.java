package com.orbit.cloud;

import java.time.Clock;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.orbit.common.TableCheck;

/** 문서 기능에 필요한 DB 칸과 표(V109)가 있는지. 없으면 문서 기능만 쉬어요 */
@Component
class DocumentSchema {

    private final TableCheck check;

    DocumentSchema(JdbcTemplate jdbc) {
        this.check = new TableCheck("retired_blobs", "문서", () -> TableCheck.exists(jdbc, "retired_blobs")
                && TableCheck.hasColumn(jdbc, "file_versions", "edit_started_at"), Clock.systemUTC());
    }

    boolean ready() {
        return check.ready();
    }
}
