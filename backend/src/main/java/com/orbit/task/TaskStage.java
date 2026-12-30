package com.orbit.task;

/**
 * 할 일 카드의 단계 (task_columns.stage). 보드는 단계마다 칸이 하나씩, 이 순서대로 4칸이에요.
 * 할 일 → 진행 중 → 검토 중 → 완료. 반려하면 검토 중 → 진행 중.
 */
public enum TaskStage {
    TODO("할 일"),
    IN_PROGRESS("진행 중"),
    REVIEW("검토 중"),
    DONE("완료");

    private final String label;

    TaskStage(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
