package com.orbit.template;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.team.TeamMenuRepository;

/** templates, template_columns 테이블을 읽어요 */
@Repository
public class TemplateRepository {

    private final JdbcTemplate jdbc;

    private final TeamMenuRepository menuRepository;

    public TemplateRepository(JdbcTemplate jdbc, TeamMenuRepository menuRepository) {
        this.jdbc = jdbc;
        this.menuRepository = menuRepository;
    }

    /** 템플릿 전체 (sort_order 순서) + 각 템플릿의 보드 열 (position 순서) */
    public List<TemplateDto.Template> findAll() {
        // 1) 템플릿 id → 보드 열 목록
        Map<Long, List<TemplateDto.Column>> columnsByTemplate = new LinkedHashMap<>();
        jdbc.query("""
                select id, template_id, name, position, is_done
                  from template_columns
                 order by template_id, position
                """, rs -> {
            columnsByTemplate
                    .computeIfAbsent(rs.getLong("template_id"), k -> new ArrayList<>())
                    .add(new TemplateDto.Column(
                            rs.getLong("id"),
                            rs.getString("name"),
                            rs.getInt("position"),
                            rs.getBoolean("is_done")));
        });

        // 2) 템플릿 목록에 열을 붙여서 돌려줘요 (새 팀 만들기에서 뺀 템플릿은 빼고)
        return jdbc.query("""
                select id, code, name, description, sort_order, default_menus
                  from templates
                 order by sort_order, id
                """, (rs, rowNum) -> new TemplateDto.Template(
                rs.getLong("id"),
                rs.getString("code"),
                rs.getString("name"),
                Templates.description(rs.getString("code"), rs.getString("description")),
                rs.getInt("sort_order"),
                columnsByTemplate.getOrDefault(rs.getLong("id"), List.of()),
                menuRepository.parseKeys(rs.getString("default_menus")),
                StarterCards.of(rs.getString("code")).stream().map(StarterCards.Card::title).toList()))
                .stream().filter(t -> !Templates.retired(t.code())).toList();
    }
}
