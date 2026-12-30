package com.orbit.chat.dto;

/** 채팅의 파일 업로드 알림 카드에 보여 줄 정보 */
public record FileBrief(long id, String name, long sizeBytes, String mimeType, boolean deleted) {
}
