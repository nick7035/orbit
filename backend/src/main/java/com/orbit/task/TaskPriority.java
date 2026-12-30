package com.orbit.task;

/** 할 일 우선순위 (tasks.priority). 정렬할 때 위에서부터 이 순서예요 */
public enum TaskPriority {
    URGENT("긴급"),
    HIGH("높음"),
    MEDIUM("보통"),
    LOW("낮음"),
    NONE("없음");

    private final String label;

    TaskPriority(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
