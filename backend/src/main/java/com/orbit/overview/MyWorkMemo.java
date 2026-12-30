package com.orbit.overview;

import java.util.ArrayList;
import java.util.List;

import com.orbit.dashboard.DashboardDtos;

/**
 * "내가 맡은 일" 메모를 만들어요 (B 담당). 남은 일의 이름만 짧게 보여 줘요.
 *
 * 예)
 *   윤리상님의 남은 일이에요
 *   - 자료 조사
 *   - 발표 대본 쓰기
 *   - 결과 보고서 정리
 */
public final class MyWorkMemo {

    /** 메모에 이름을 몇 개까지 보여 줄지 (넘으면 "외 N개") */
    public static final int MAX_LINES = 6;

    private MyWorkMemo() {
    }

    /**
     * @param name    내 이름 (화면에 보이는 이름)
     * @param mine    나에게 맡겨진 카드 수·완료 수
     * @param myOpen  아직 안 끝난 내 카드 (마감 빠른 순, 마감 없는 카드는 뒤)
     */
    public static OverviewDtos.Memo of(String name, DashboardDtos.Rate mine, List<DashboardDtos.TaskItem> myOpen) {
        boolean noName = name == null || name.isBlank();

        if (mine.total() == 0) {
            return new OverviewDtos.Memo((noName ? "나" : name + "님") + "에게 맡겨진 일이 아직 없어요",
                    List.of("할 일 보드에서 카드 담당자를 나로 정하면 여기에 보여요"));
        }
        if (myOpen.isEmpty()) {
            return new OverviewDtos.Memo((noName ? "나는" : name + "님은") + " 맡은 일을 모두 끝냈어요 🎉", List.of());
        }

        List<String> lines = new ArrayList<>();
        myOpen.stream().limit(MAX_LINES).forEach(t -> lines.add(t.title()));
        if (myOpen.size() > MAX_LINES) {
            lines.add("외 " + (myOpen.size() - MAX_LINES) + "개");
        }
        return new OverviewDtos.Memo((noName ? "내" : name + "님의") + " 남은 일이에요", lines);
    }
}
