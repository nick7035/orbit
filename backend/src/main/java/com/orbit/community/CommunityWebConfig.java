package com.orbit.community;

import java.time.Clock;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.orbit.common.TableCheck;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** 커뮤니티 표(V73 · V74 · V75)가 없으면 커뮤니티 API 만 503 이에요. 모든 주소를 여기서 한 번에 막아요 */
@Configuration
public class CommunityWebConfig implements WebMvcConfigurer {

    private final TableCheck tables;
    private final CommunityAnonLimit anonLimit;

    public CommunityWebConfig(JdbcTemplate jdbc, CommunityAnonLimit anonLimit) {
        this.anonLimit = anonLimit;
        // 첫 표, 신고 표, 질문의 숨김 칸(V74), 설정 확인 표(V75)를 봐요
        this.tables = new TableCheck("community.community_profiles.avatar · community.recipe_reports · "
                + "community.recipe_comments.hidden_at · community.recipe_setup_reviews · community.contest_entries · community.contest_votes · "
                + "community.recipe_follows · orbit.teams.personal · community.recipe_follows.folder_id · file_count · community.recipe_roles · community.recipes.category · "
                + "community.community_notifications · community.member_follows",
                "커뮤니티",
                () -> TableCheck.exists(jdbc, "community.community_profiles")
                        && TableCheck.hasColumn(jdbc, "community.community_profiles", "avatar")
                        && TableCheck.exists(jdbc, "community.recipe_reports")
                        && TableCheck.exists(jdbc, "community.recipe_setup_reviews")
                        // 콘테스트(V76)
                        && TableCheck.exists(jdbc, "community.contest_entries")
                        // 발사(V77): 기록 표와 개인 공간 칸
                        && TableCheck.exists(jdbc, "community.recipe_follows")
                        && TableCheck.hasColumn(jdbc, "orbit.teams", "personal")
                        // 콘테스트 투표(V79)
                        && TableCheck.exists(jdbc, "community.contest_votes")
                        && TableCheck.hasColumn(jdbc, "community.recipe_comments", "hidden_at")
                        // 발사 파일(V83)
                        && TableCheck.hasColumn(jdbc, "community.recipe_follows", "folder_id")
                        && TableCheck.hasColumn(jdbc, "community.recipe_follows", "file_count")
                        // 역할 · 모델(V88)
                        && TableCheck.exists(jdbc, "community.recipe_roles")
                        // 카테고리(V90)
                        && TableCheck.hasColumn(jdbc, "community.recipes", "category")
                        // 알림(V98)
                        && TableCheck.exists(jdbc, "community.community_notifications")
                        // 사람 팔로우(V108)
                        && TableCheck.exists(jdbc, "community.member_follows"),
                Clock.systemDefaultZone());
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if (!tables.ready()) {
                    throw new BusinessException(ErrorCode.COMMUNITY_NOT_READY);
                }
                return true;
            }
        }).addPathPatterns("/api/community/**");
        // 표 확인(503) 다음: 로그인 안 한 요청을 주소별로 세요
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                anonLimit.check(request, response);
                return true;
            }
        }).addPathPatterns("/api/community/**");
    }
}
