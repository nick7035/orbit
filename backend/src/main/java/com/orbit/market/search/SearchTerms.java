package com.orbit.market.search;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 많이 찾는 검색어에 넣어도 되는 말인지 고르고, 같은 말끼리 모이게 다듬어요 */
final class SearchTerms {

    static final int MAX = 20;
    private static final Pattern SPACES = Pattern.compile("\\s+");
    /** 글자·숫자와 검색어에 흔한 기호만. 이메일(@)·주소(/)는 여기서 빠져요 */
    private static final Pattern ALLOWED = Pattern.compile("[\\p{L}\\p{N} +#&.\\-]+");
    private static final Pattern HAS_LETTER = Pattern.compile(".*(?:[가-힣]|[a-z]{2}).*");
    /** 전화번호·계좌번호처럼 긴 숫자 */
    private static final Pattern LONG_NUMBER = Pattern.compile("(?:\\d[ .\\-]*){5,}");
    private static final Pattern DOMAIN = Pattern.compile("(?:^|\\s)www\\.|\\.(?:com|net|org|kr|io)(?:\\s|$)");
    private static final List<String> BLOCKED = List.of("씨발", "시발", "ㅅㅂ", "병신", "ㅂㅅ", "개새끼", "좆", "섹스", "야동",
            "포르노", "성매매", "조건만남", "마약", "필로폰", "대마", "도박", "토토", "카지노", "자살", "fuck", "porn", "sex", "casino");

    private SearchTerms() {
    }

    /** 띄어쓰기만 다른 말('로고디자인', '로고 디자인')을 같은 말로 볼 때 쓰는 이름 */
    static String key(String term) {
        return term.replace(" ", "");
    }

    /** 추천에 쓸 말. 쓰지 않을 말이면 null */
    static String clean(String raw) {
        if (raw == null || raw.length() > 100) {
            return null;
        }
        String s = SPACES.matcher(Normalizer.normalize(raw, Normalizer.Form.NFKC)).replaceAll(" ").strip().toLowerCase(Locale.ROOT);
        if (s.length() < 2 || s.length() > MAX || !ALLOWED.matcher(s).matches() || !HAS_LETTER.matcher(s).matches()
                || LONG_NUMBER.matcher(s).find() || DOMAIN.matcher(s).find()) {
            return null;
        }
        String joined = key(s);
        return BLOCKED.stream().anyMatch(joined::contains) ? null : s;
    }
}
