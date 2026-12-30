package com.orbit.user.dto;

import java.time.Instant;

import com.orbit.user.User;
import com.orbit.user.avatar.UserAvatars;

import io.swagger.v3.oas.annotations.media.Schema;

/** 회원 정보 응답. 비밀번호 해시는 절대 내보내지 않아요. */
public record UserResponse(
        Long id,
        String email,
        String name,
        @Schema(description = "별명. 없으면 null")
        String nickname,
        @Schema(description = "화면에 보여 줄 이름: 별명이 있으면 별명, 없으면 이름")
        String displayName,
        Instant createdAt,
        @Schema(description = "이메일 인증 여부. 내 정보(/api/users/me)에서만 채워요. 인증 기능이 꺼져 있거나 대체 이메일이면 null")
        Boolean emailVerified,
        @Schema(description = "비밀번호가 있는지(소셜로만 가입했으면 false). 내 정보에서만 채워요")
        Boolean hasPassword,
        @Schema(description = "프로필 사진 주소. 올린 사진(/api/users/avatars/…)이나 기본 이미지(/avatars/….svg)만 나오고, 없으면 null")
        String avatarUrl) {

    public static UserResponse from(User user) {
        return new UserResponse(user.getId(), user.getEmail(), user.getName(), user.getNickname(),
                user.displayName(), user.getCreatedAt(), null, null, UserAvatars.shown(user.getAvatarUrl()));
    }

    /** 내 정보 응답에만 채우는 칸 */
    public UserResponse forMe(Boolean verified, boolean password) {
        return new UserResponse(id, email, name, nickname, displayName, createdAt, verified, password, avatarUrl);
    }
}
