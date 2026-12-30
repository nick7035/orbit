package com.orbit.template;

import java.util.List;

/** 템플릿으로 팀을 만들면 할 일 칸에 미리 들어 있는 카드. 지금은 개발 프로젝트만 있어요 */
public final class StarterCards {

    public record Card(String title, String description) {
    }

    private static final List<Card> DEV = List.of(
            new Card("GitHub 저장소 연결하기",
                    "팀 설정 → GitHub 저장소에서 함께 쓸 저장소를 연결해요. 연결하면 커밋과 PR 을 Orbit 에서 같이 볼 수 있어요."),
            new Card("개발 환경 맞추기",
                    "언어·프레임워크 버전과 실행 방법을 README 에 적고, 팀원 모두 자기 컴퓨터에서 한 번씩 켜 봐요."),
            new Card("브랜치·커밋 규칙 정하기",
                    "브랜치 이름, 커밋 메시지, PR 을 누가 확인하고 합칠지 정해요."),
            new Card("첫 기능 정하고 역할 나누기",
                    "가장 먼저 만들 기능 하나를 골라 할 일로 쪼개고 담당자를 정해요."),
            new Card("첫 배포 해 보기",
                    "작은 화면 하나라도 일찍 올려 봐요. 배포 문제를 마감 직전에 만나지 않게요."));

    private StarterCards() {
    }

    public static List<Card> of(String template) {
        return "DEV".equals(template) ? DEV : List.of();
    }
}
