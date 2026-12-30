package com.orbit.chat.link;

/** 링크 카드에 보여 줄 정보. 못 읽었으면 모두 null 이고, 화면은 주소와 첫 글자로 보여 줘요 */
public record LinkPreview(String title, String description, String imageUrl) {

    public static final LinkPreview EMPTY = new LinkPreview(null, null, null);
}
