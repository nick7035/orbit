package com.orbit.team;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 팀 (teams). 초대 기능에서 필요한 칸만 담았어요.
 * 팀 생성을 만들 때 나머지 칸(template, features 등)을 추가해서 쓰세요.
 */
@Entity
@Table(name = "teams")
public class Team {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    /** 없으면 화면에서 팀 이름 첫 글자로 기본 이미지를 그려요 */
    @Column(name = "image_url")
    private String imageUrl;

    @Column
    private String intro;

    /** 가입 주소 (/join/{slug}). 바꾸기는 TeamService 의 SQL 로 해요 */
    @Column(nullable = false)
    private String slug;

    protected Team() {
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public String getIntro() {
        return intro;
    }

    public String getSlug() {
        return slug;
    }
}
