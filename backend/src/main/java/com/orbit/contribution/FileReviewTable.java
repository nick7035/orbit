package com.orbit.contribution;

import java.time.Clock;

import org.springframework.stereotype.Component;

import com.orbit.common.TableCheck;

/**
 * 파일 검토 표(file_reviews)가 DB 에 있는지. 공용 DB 에 마이그레이션을 아직 안 했으면
 * 기여도의 파일 점수만 꺼지고 나머지는 그대로 돌아가요.
 */
@Component
public class FileReviewTable {

    private final TableCheck check;

    public FileReviewTable(FileReviewRepository repository, Clock clock) {
        this.check = new TableCheck("file_reviews", "기여도 파일 점수", repository::tableExists, clock);
    }

    public boolean ready() {
        return check.ready();
    }
}
