package com.orbit.community;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.orbit.community.CommunityDtos.Author;
import com.orbit.community.CommunityDtos.Image;

/** "이 설계도로 만들었어요" 요청과 응답. 회원 번호 · 이메일 · 팀 이름은 담지 않아요 */
public final class ResultDtos {

    private ResultDtos() {
    }

    /**
     * 사이트 주소(필수, http(s)://) + 한 줄 소개(필수, 100자) + 사진(선택, 5장까지. 보일 순서대로).
     * imageTokens 가 null 이면 있던 사진을 그대로 둬요 (사진 칸이 없던 예전 화면에서 고쳐도 사진이 안 사라지게). 빈 목록이면 모두 빼요.
     * tools · models(하나 이상, 10개까지) · effort(LOW | MEDIUM | HIGH | MAX) 는 필수예요
     */
    public record ResultForm(String siteUrl, String note, List<String> imageTokens, List<String> tools,
                             List<String> models, String effort, Instant baseUpdatedAt) {
    }

    /** hidden 은 쓴 사람과 운영자에게만 true 로 와요 (남에게는 숨긴 것이 아예 안 와요) */
    public record Result(long id, Author author, String siteUrl, String note, List<Image> images,
                         List<String> tools, List<String> models, String effort, Instant createdAt,
                         boolean mine, boolean hidden,
                         @JsonInclude(JsonInclude.Include.NON_NULL) Instant updatedAt) {
    }

    /**
     * items: 최신 순 12개. 숨긴 것은 빼요 (운영자에게는 hidden 으로 같이 와요).
     * mine: 내 결과물 (숨겨졌어도 와요, 없으면 null). canAdd: 지금 올릴 수 있는지
     */
    public record ResultPage(List<Result> items, boolean hasNext, long total, Result mine, boolean canAdd) {
    }
}
