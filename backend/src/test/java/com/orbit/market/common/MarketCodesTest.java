package com.orbit.market.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.orbit.market.common.MarketCodes.Category;

class MarketCodesTest {

    @Test
    void 검색어가_분야_이름에_들어_있으면_그_분야를_찾아요() {
        assertThat(Category.matching("웹사이트")).containsExactly("DEV_WEB");
        assertThat(Category.matching(" 웹 사이트제작 ")).containsExactly("DEV_WEB");
        assertThat(Category.matching("ppt")).containsExactly("DOC");
        assertThat(Category.matching("PPT 문서")).containsExactly("DOC");
    }

    @Test
    void 분야_이름과_상관없거나_글자가_없는_검색어는_아무_분야도_안_걸려요() {
        assertThat(Category.matching("강아지")).isEmpty();
        assertThat(Category.matching("%")).isEmpty();
        assertThat(Category.matching("  ")).isEmpty();
    }
}
