package com.orbit.overview;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.orbit.dashboard.DashboardDtos;

/** 내 일 메모 규칙 (DB 없이 돌아가요) */
class MyWorkMemoTest {

    static DashboardDtos.TaskItem task(int number, String title) {
        return new DashboardDtos.TaskItem((long) number, number, title, "진행 중", 10L, "윤리상", LocalDate.of(2026, 12, 1), 5);
    }

    @Test
    void 맡은_일이_없으면_안내만() {
        OverviewDtos.Memo memo = MyWorkMemo.of("윤리상", DashboardDtos.Rate.of(0, 0), List.of());

        assertThat(memo.headline()).isEqualTo("윤리상님에게 맡겨진 일이 아직 없어요");
    }

    @Test
    void 다_끝냈으면_축하() {
        OverviewDtos.Memo memo = MyWorkMemo.of("윤리상", DashboardDtos.Rate.of(3, 3), List.of());

        assertThat(memo.headline()).isEqualTo("윤리상님은 맡은 일을 모두 끝냈어요 🎉");
        assertThat(memo.lines()).isEmpty();
    }

    @Test
    void 남은_일은_이름만() {
        OverviewDtos.Memo memo = MyWorkMemo.of("윤리상", DashboardDtos.Rate.of(5, 2),
                List.of(task(4, "자료 조사"), task(7, "발표 대본 쓰기"), task(9, "결과 보고서 정리")));

        assertThat(memo.headline()).isEqualTo("윤리상님의 남은 일이에요");
        assertThat(memo.lines()).containsExactly("자료 조사", "발표 대본 쓰기", "결과 보고서 정리");
    }

    @Test
    void 너무_많으면_외_N개() {
        List<DashboardDtos.TaskItem> open = IntStream.rangeClosed(1, 8).mapToObj(i -> task(i, "일 " + i)).toList();

        OverviewDtos.Memo memo = MyWorkMemo.of("윤리상", DashboardDtos.Rate.of(8, 0), open);

        assertThat(memo.lines()).hasSize(MyWorkMemo.MAX_LINES + 1);
        assertThat(memo.lines().getLast()).isEqualTo("외 2개");
    }
}
