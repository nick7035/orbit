package com.orbit.common;

/** 화면이 요청마다 만드는 번호. 답을 못 받아 다시 보낸 요청을 알아봐요 (chat_messages · dm_messages 의 client_key, V110) */
public final class ClientKey {

    static final int MAX = 64;

    private ClientKey() {
    }

    /** 비었거나 이상한 값이면 null (번호 없이 보낸 것과 같아요) */
    public static String clean(String key) {
        if (key == null || key.isBlank() || key.length() > MAX || key.indexOf('\0') >= 0) {
            return null;
        }
        return key;
    }
}
