package com.orbit.user;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;

/**
 * 회원 (users 테이블).
 * 테이블은 Flyway(V2__member_team.sql)가 만들고, 여기서는 컬럼에 맞춰 연결만 해요.
 * 방해 금지(dnd_*) 컬럼은 알림 기능을 만들 때 추가로 연결하면 돼요 (지금은 DB 기본값이 들어가요).
 */
/** 고친 칸만 UPDATE 해요: 사진(avatar_url)과 이름이 동시에 바뀌어도 서로 덮어쓰지 않아요 */
@Entity
@DynamicUpdate
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String email;

    /** BCrypt 해시. 소셜 로그인만 쓰는 회원은 null */
    @Column(name = "password_hash")
    private String passwordHash;

    @Column(nullable = false, length = 100)
    private String name;

    /** 화면에 보여 줄 별명. 없으면 name 을 보여 줘요 (V14) */
    @Column(length = 50)
    private String nickname;

    @Column(name = "avatar_url", length = 500)
    private String avatarUrl;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected User() {
        // JPA 용
    }

    private User(String email, String passwordHash, String name) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.name = name;
    }

    /** 이메일 회원가입. passwordHash 는 반드시 암호화된 값이어야 해요. */
    public static User signUp(String email, String passwordHash, String name) {
        return new User(email, passwordHash, name);
    }

    /** 소셜 로그인(GitHub·카카오)으로 처음 들어온 회원. 비밀번호가 없어요 */
    public static User social(String email, String name, String avatarUrl) {
        User u = new User(email, null, name);
        u.avatarUrl = avatarUrl == null || avatarUrl.isBlank() || avatarUrl.length() > 500 ? null : avatarUrl;
        return u;
    }

    /** 내 정보 수정: 이름과 별명. 별명이 비어 있으면 지워요(이름이 보여요) */
    public void changeProfile(String name, String nickname) {
        this.name = name.strip();
        this.nickname = nickname == null || nickname.isBlank() ? null : nickname.strip();
    }

    /** 프로필 사진 주소 바꾸기 (null 이면 지워요). 수정 시각은 저장할 때 같이 바뀌어요 */
    public void changeAvatar(String url) {
        this.avatarUrl = url;
    }

    /** 비밀번호 변경. newPasswordHash 는 반드시 암호화된 값이어야 해요. */
    public void changePassword(String newPasswordHash) {
        this.passwordHash = newPasswordHash;
    }

    /** 화면에 보여 줄 이름: 닉네임이 있으면 닉네임, 없으면 이름 */
    public String displayName() {
        return nickname != null && !nickname.isBlank() ? nickname : name;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public Long getId() { return id; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public String getName() { return name; }
    public String getNickname() { return nickname; }
    public String getAvatarUrl() { return avatarUrl; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
