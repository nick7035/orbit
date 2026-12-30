package com.orbit.chat.link;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 채팅 글에서 http(s) 주소를 찾아요. 화면(MessageItem 의 linkifyText)이 링크로 보여 주는 것과 같은 규칙이에요 */
public final class ChatLinks {

    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"']+");
    /** 주소 끝에 붙은 문장 부호는 링크에서 빼요 */
    private static final Pattern TRAILING = Pattern.compile("[.,!?;:)\\]}'\"…]+$");
    private static final Pattern VALID = Pattern.compile("^https?://[^/\\s].*");

    private ChatLinks() {
    }

    public static List<String> of(String content) {
        List<String> out = new ArrayList<>();
        if (content == null) {
            return out;
        }
        Matcher m = URL.matcher(content);
        while (m.find()) {
            String url = TRAILING.matcher(m.group()).replaceFirst("");
            if (VALID.matcher(url).matches()) {
                out.add(url);
            }
        }
        return out;
    }
}
