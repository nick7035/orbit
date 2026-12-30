package com.orbit.market.search;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SearchTermsTest {

    @ParameterizedTest
    @CsvSource({"'  로고   디자인 ', 로고 디자인", "LOGO, logo", "Node.js, node.js", "C++ 과외, c++ 과외", "3D 모델링, 3d 모델링", "2026 달력, 2026 달력"})
    void 같은_말끼리_모이게_다듬어요(String raw, String expected) {
        assertThat(SearchTerms.clean(raw)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a", "앱", "12", "ㅋㅋㅋ", "kim@x.com", "010-1234-5678", "홍길동 01012345678", "https://a.com/b", "www.naver.com",
            "naver.com", "병 신", "FUCK you", "스무 글자가 넘는 아주 긴 검색어는 추천하지 않아요"})
    void 개인정보나_나쁜_말은_추천에_쓰지_않아요(String raw) {
        assertThat(SearchTerms.clean(raw)).isNull();
    }
}
