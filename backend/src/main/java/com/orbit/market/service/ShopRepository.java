package com.orbit.market.service;

import static com.orbit.market.profile.ProfileRepository.dbl;
import static com.orbit.market.profile.ProfileRepository.strings;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.market.common.MarketCodes;
import com.orbit.market.common.MilestonePlan;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 서비스 판매 (services, service_packages, service_options, service_portfolios) 와 마켓 목록.
 * 인증 숫자는 market_profile_stats 뷰에서, 구매 수는 contracts(취소 제외)에서 세요.
 */
@Repository
public class ShopRepository {

    private static final String SEP = "\u001f";

    /*
     * 인기 점수 (인기순 정렬과 둘러보기 배너에 써요). 계산식은 docs/마켓-인기순.md 와 같아요.
     *   (결제된 외주 수 + 최근 90일 외주 수) × 10 × 평점 배율 + 후기 수 × 3 + 다시 맡긴 의뢰인 × 5 + 신규 보너스 + 조회 점수
     *   - 결제된 외주: 진행 중·완료·분쟁 (결제 대기·취소는 빼요). 최근 90일 것은 한 번 더 세서 요즘 잘 나가는 쪽이 올라와요
     *   - 평점 배율: (평점 합 + 4점 × 3) / (후기 수 + 3) / 5. 후기가 없으면 0.8, 평점이 낮으면 크게 깎여요 (후기 몇 개로 휘둘리지 않게 4점 3개를 깔아 둬요)
     *   - 신규 보너스: 만든 지 14일 동안 20점에서 0점으로 줄어요 (최근 외주 1건 정도). 처음 시작한 작업자도 보이게
     *   - 조회 점수 (서비스만): 최근 30일 조회수 × 0.5, 최대 30점. 조회만으로 실제 외주가 많은 서비스를 이기지 못하게 막아 둬요
     */
    static final int NEW_DAYS = 14;

    private static final String NEW_BONUS = "greatest(0, 20 * (1 - extract(epoch from (now() - %s)) / (" + NEW_DAYS + " * 86400.0)))";

    /** 찾기에 나오는 프로필: 공개했고 의뢰를 받는 중. 쉬는 동안에는 프로필과 그 서비스가 찾기에서 같이 빠져요 */
    private static final String OPEN_PROFILE = "p.is_public and p.available";

    /** 서비스 카드 한 줄 */
    private static final String CARD_SELECT = """
            select s.id, s.title, s.category, s.thumbnail_url, s.status, s.created_at,
                   (select min(k.price) from service_packages k where k.service_id = s.id) as min_price,
                   p.id as profile_id, coalesce(t.name, nullif(u.nickname, ''), u.name) as profile_name, p.owner_type, p.avatar_url,
                   coalesce(st.verified_projects, 0) as verified_projects, coalesce(st.review_count, 0) as review_count,
                   st.avg_rating, st.first_reply_minutes, coalesce(st.repeat_clients, 0) as repeat_clients,
                   sv.orders, s.view_count, s.created_at > now() - interval '%d days' as is_new,
                   ((sv.orders + sv.recent) * 10.0 * (coalesce(sv.rating_sum, 0) + 12.0) / (sv.reviews + 3) / 5
                    + sv.reviews * 3 + coalesce(st.repeat_clients, 0) * 5 + %s
                    + least(30, vw.recent * 0.5)) as popularity
              from services s
              join market_profiles p on p.id = s.profile_id
              left join users u on u.id = p.user_id
              left join teams t on t.id = p.team_id
              left join market_profile_stats st on st.profile_id = p.id
              cross join lateral (
                    select count(*) filter (where c.status in ('IN_PROGRESS', 'COMPLETED', 'DISPUTED'))::int as orders,
                           count(*) filter (where c.status in ('IN_PROGRESS', 'COMPLETED', 'DISPUTED')
                                              and c.created_at > now() - interval '90 days')::int as recent,
                           count(r.id) filter (where not r.hidden)::int as reviews,
                           sum(r.rating) filter (where not r.hidden) as rating_sum
                      from contracts c
                      join service_packages k on k.id = c.package_id
                      left join reviews r on r.contract_id = c.id
                     where k.service_id = s.id) sv
              cross join lateral (
                    select count(*) as recent from service_views v
                     where v.service_id = s.id and v.viewed_on > (now() at time zone 'Asia/Seoul')::date - 30) vw
            """.formatted(NEW_DAYS, NEW_BONUS.formatted("s.created_at"));

    private final JdbcTemplate jdbc;

    private final JsonMapper json;

    public ShopRepository(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    private static final TypeReference<List<MilestonePlan.Step>> STEPS = new TypeReference<>() {
    };

    private List<MilestonePlan.Step> steps(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return json.readValue(text, STEPS);
    }

    // ── 목록 ────────────────────────────────────────────

    /** 판매 중인 서비스. 거르기 값이 null 이면 그 조건은 빼요 */
    public List<ShopDtos.ServiceCard> publishedCards(ShopDtos.ListFilter f) {
        return publishedCards(f, 60, 0);
    }

    /** 판매 중인 서비스 한 페이지 */
    public List<ShopDtos.ServiceCard> publishedCards(ShopDtos.ListFilter f, int limit, int offset) {
        Object[] q = publishedQuery(f);
        return jdbc.query((String) q[0] + " limit " + limit + " offset " + offset, ShopRepository::card, (Object[]) q[1]);
    }

    /** 이 번호들 중 판매 중인 서비스 (찜 목록) */
    public List<ShopDtos.ServiceCard> publishedCardsByIds(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.query(CARD_SELECT + " where s.status = 'PUBLISHED' and s.id = any (?::bigint[])", ShopRepository::card,
                (Object) ids.toArray(Long[]::new));
    }

    /** 판매 중인 서비스 수 (같은 거르기) */
    public long countPublished(ShopDtos.ListFilter f) {
        Object[] q = publishedQuery(f);
        Long n = jdbc.queryForObject("select count(*) from (" + q[0] + ") x", Long.class, (Object[]) q[1]);
        return n == null ? 0 : n;
    }

    private Object[] publishedQuery(ShopDtos.ListFilter f) {
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" where s.status = 'PUBLISHED' and " + OPEN_PROFILE);
        if (ShopDtos.NO_CATEGORY.equals(f.category())) {
            where.append(" and coalesce(s.category, '') = ''");
        } else if (f.category() != null) {
            where.append(" and s.category = ?");
            args.add(f.category());
        }
        if (f.ownerType() != null) {
            where.append(" and p.owner_type = ?");
            args.add(f.ownerType());
        }
        if (f.verifiedOnly()) {
            where.append(" and coalesce(st.verified_projects, 0) > 0");
        }
        if (f.q() != null) {
            where.append(" and (s.title ilike ? or s.description ilike ? or coalesce(t.name, nullif(u.nickname, ''), u.name) ilike ?"
                    + " or s.category = any (?::text[]))");
            String like = like(f.q());
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(MarketCodes.Category.matching(f.q())); // 분야 이름으로도 ("웹사이트" → 웹사이트 제작 서비스)
        }
        String price = "(select min(k.price) from service_packages k where k.service_id = s.id)";
        priceRange(where, args, price, f);
        String order = switch (f.sort()) {
            case "popular" -> " order by popularity desc, s.created_at desc, s.id desc";
            case "rating" -> " order by st.avg_rating desc nulls last, review_count desc, s.created_at desc, s.id desc";
            case "reviews" -> " order by review_count desc, s.created_at desc, s.id desc";
            default -> " order by s.created_at desc, s.id desc";
        };
        return new Object[] {CARD_SELECT + where + order, args.toArray()};
    }

    /** 검색어 → ilike 패턴 (%, _ 는 글자 그대로) */
    private static String like(String q) {
        return "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    /** "○○원부터" 가격으로 거르기 */
    private static void priceRange(StringBuilder where, List<Object> args, String priceExpr, ShopDtos.ListFilter f) {
        if (f.minPrice() != null) {
            where.append(" and ").append(priceExpr).append(" >= ?");
            args.add(f.minPrice());
        }
        if (f.maxPrice() != null) {
            where.append(" and ").append(priceExpr).append(" <= ?");
            args.add(f.maxPrice());
        }
    }

    /** 한 프로필의 서비스 (publishedOnly 면 판매 중인 것만) */
    public List<ShopDtos.ServiceCard> cardsOfProfile(Long profileId, boolean publishedOnly) {
        return jdbc.query(CARD_SELECT + " where s.profile_id = ?" + (publishedOnly ? " and s.status = 'PUBLISHED'" : " and s.status <> 'DELETED'")
                + " order by s.created_at desc", ShopRepository::card, profileId);
    }

    public Optional<ShopDtos.ServiceCard> card(Long serviceId) {
        return jdbc.query(CARD_SELECT + " where s.id = ?", ShopRepository::card, serviceId).stream().findFirst();
    }

    /** 맡길 사람 찾기: 공개한 프로필 (대표 작업 showcase 는 비워서 돌려줘요. ShopService 가 채워요) */
    public List<ShopDtos.ProfileCard> publicProfiles(ShopDtos.ListFilter f) {
        return publicProfiles(f, 60, 0);
    }

    /** 공개 프로필 한 페이지 */
    public List<ShopDtos.ProfileCard> publicProfiles(ShopDtos.ListFilter f, int limit, int offset) {
        Object[] q = profilesQuery(f, true);
        return jdbc.query((String) q[0] + " limit " + limit + " offset " + offset, ShopRepository::profileCard, (Object[]) q[1]);
    }

    /** 이 번호들 중 공개 프로필 (찜 목록) */
    public List<ShopDtos.ProfileCard> publicProfilesByIds(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        Object[] q = profilesQuery(new ShopDtos.ListFilter(null, null, false, "latest", null, null, null), false);
        return jdbc.query("select * from (" + q[0] + ") x where x.id = any (?::bigint[])", ShopRepository::profileCard,
                (Object) ids.toArray(Long[]::new));
    }

    /** 공개 프로필 수 (같은 거르기) */
    public long countProfiles(ShopDtos.ListFilter f) {
        Object[] q = profilesQuery(f, true);
        Long n = jdbc.queryForObject("select count(*) from (" + q[0] + ") x", Long.class, (Object[]) q[1]);
        return n == null ? 0 : n;
    }

    /** openOnly: 의뢰를 받는 사람만 (찾기). false 면 쉬는 중이어도 (찜 목록: '쉬는 중' 으로 보여요) */
    private Object[] profilesQuery(ShopDtos.ListFilter f, boolean openOnly) {
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(openOnly ? " where " + OPEN_PROFILE : " where p.is_public");
        if (ShopDtos.NO_CATEGORY.equals(f.category())) {
            where.append(" and coalesce(cardinality(p.categories), 0) = 0");
        } else if (f.category() != null) {
            where.append(" and (? = any(p.categories) or exists (select 1 from services s where s.profile_id = p.id"
                    + " and s.status = 'PUBLISHED' and s.category = ?))");
            args.add(f.category());
            args.add(f.category());
        }
        if (f.ownerType() != null) {
            where.append(" and p.owner_type = ?");
            args.add(f.ownerType());
        }
        if (f.verifiedOnly()) {
            where.append(" and coalesce(st.verified_projects, 0) > 0");
        }
        if (f.q() != null) {
            where.append(" and (coalesce(t.name, nullif(u.nickname, ''), u.name) ilike ? or p.headline ilike ? or p.bio ilike ?"
                    + " or array_to_string(p.skills, ' ') ilike ? or p.categories::text[] && ?::text[]"
                    + " or exists (select 1 from services s where s.profile_id = p.id and s.status = 'PUBLISHED' and s.category = any (?::text[])))");
            String like = like(f.q());
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
            String[] named = MarketCodes.Category.matching(f.q()); // 분야 이름으로도. 분야 거르기처럼 파는 서비스의 분야까지 봐요
            args.add(named);
            args.add(named);
        }
        priceRange(where, args, "(select min(k.price) from services s join service_packages k on k.service_id = s.id"
                + " where s.profile_id = p.id and s.status = 'PUBLISHED')", f);
        String order = switch (f.sort()) {
            case "popular" -> " order by popularity desc, p.created_at desc, p.id desc";
            case "rating" -> " order by st.avg_rating desc nulls last, review_count desc, p.created_at desc, p.id desc";
            case "reviews" -> " order by review_count desc, p.created_at desc, p.id desc";
            default -> " order by p.created_at desc, p.id desc";
        };
        return new Object[] {"""
                select p.id, p.owner_type, coalesce(t.name, nullif(u.nickname, ''), u.name) as name, p.headline, p.categories, p.skills, p.avatar_url,
                       p.available, p.created_at,
                       coalesce(st.verified_projects, 0) as verified_projects,
                       coalesce(st.completed_contracts, 0) as completed_contracts,
                       coalesce(st.review_count, 0) as review_count, st.avg_rating, st.first_reply_minutes,
                       coalesce(st.repeat_clients, 0) as repeat_clients,
                       (select min(k.price) from services s join service_packages k on k.service_id = s.id
                         where s.profile_id = p.id and s.status = 'PUBLISHED') as min_price,
                       (select count(*) from services s where s.profile_id = p.id and s.status = 'PUBLISHED') as service_count,
                       p.created_at > now() - interval '%d days' as is_new,
                       ((pv.done + pv.recent) * 10.0 * (coalesce(st.avg_rating * st.review_count, 0) + 12.0)
                          / (coalesce(st.review_count, 0) + 3) / 5
                        + coalesce(st.review_count, 0) * 3 + coalesce(st.repeat_clients, 0) * 5 + %s) as popularity
                  from market_profiles p
                  left join users u on u.id = p.user_id
                  left join teams t on t.id = p.team_id
                  left join market_profile_stats st on st.profile_id = p.id
                  cross join lateral (
                        select count(*) filter (where c.status = 'COMPLETED')::int as done,
                               count(*) filter (where c.status = 'COMPLETED' and c.completed_at > now() - interval '90 days')::int as recent
                          from contracts c where c.profile_id = p.id) pv
                """.formatted(NEW_DAYS, NEW_BONUS.formatted("p.created_at")) + where + order, args.toArray()};
    }

    private static ShopDtos.ProfileCard profileCard(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new ShopDtos.ProfileCard(rs.getLong("id"),
                rs.getString("owner_type"), rs.getString("name"), rs.getString("headline"),
                strings(rs.getArray("categories")), strings(rs.getArray("skills")), rs.getBoolean("available"),
                rs.getInt("verified_projects"), rs.getInt("completed_contracts"), rs.getInt("review_count"),
                dbl(rs, "avg_rating"), (Integer) rs.getObject("min_price"), rs.getInt("service_count"),
                dbl(rs, "first_reply_minutes"), rs.getInt("repeat_clients"), List.of(), rs.getString("avatar_url"),
                rs.getBoolean("is_new"), Math.round(rs.getDouble("popularity") * 10) / 10.0);
    }

    /** 여러 프로필의 공개 포트폴리오(Orbit 팀 프로젝트) 제목 (프로필 카드의 대표 작업용) */
    public List<ShopDtos.Showcase> publicPortfolios(List<Long> profileIds, java.util.Map<Long, Long> ownerOut) {
        if (profileIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query("""
                select f.id, f.profile_id, coalesce(f.title, t.name) as title, f.cover_url
                  from portfolios f join teams t on t.id = f.team_id
                 where f.is_public and f.profile_id = any (?::bigint[])
                 order by f.profile_id, f.sort_order, f.id
                """, (rs, i) -> {
                    ownerOut.put(rs.getLong("id"), rs.getLong("profile_id"));
                    return new ShopDtos.Showcase("ORBIT", rs.getLong("id"), rs.getString("title"), rs.getString("cover_url"));
                }, (Object) profileIds.toArray(Long[]::new));
    }

    // ── 서비스 한 개 ────────────────────────────────────

    public Optional<ServiceRow> find(Long serviceId) {
        return jdbc.query("select id, profile_id, title, category, description, thumbnail_url, status from services where id = ? and status <> 'DELETED'",
                (rs, i) -> new ServiceRow(rs.getLong("id"), rs.getLong("profile_id"), rs.getString("title"),
                        rs.getString("category"), rs.getString("description"), rs.getString("thumbnail_url"),
                        rs.getString("status")), serviceId).stream().findFirst();
    }

    public record ServiceRow(Long id, Long profileId, String title, String category, String description,
                             String thumbnailUrl, String status) {}

    public List<ShopDtos.Package> packages(Long serviceId) {
        return jdbc.query("""
                select id, tier, name, price, days, revisions, description, includes, milestones::text as milestones
                  from service_packages
                 where service_id = ? order by case tier when 'BASIC' then 1 when 'STANDARD' then 2 else 3 end
                """, (rs, i) -> new ShopDtos.Package(rs.getLong("id"), rs.getString("tier"), rs.getString("name"),
                rs.getInt("price"), rs.getInt("days"), rs.getInt("revisions"), rs.getString("description"),
                strings(rs.getArray("includes")), steps(rs.getString("milestones"))), serviceId);
    }

    public List<ShopDtos.Option> options(Long serviceId) {
        return jdbc.query("select id, title, price, extra_days from service_options where service_id = ? order by sort_order, id",
                (rs, i) -> new ShopDtos.Option(rs.getLong("id"), rs.getString("title"), rs.getInt("price"),
                        rs.getInt("extra_days")), serviceId);
    }

    /** 서비스에 붙인 포트폴리오 (publicOnly 면 공개한 것만) */
    public List<ShopDtos.PortfolioBrief> portfolios(Long serviceId, boolean publicOnly) {
        return jdbc.query("""
                select f.id, f.team_id, coalesce(f.title, t.name) as title, f.summary, f.visibility, f.is_public
                  from service_portfolios sp
                  join portfolios f on f.id = sp.portfolio_id
                  join teams t on t.id = f.team_id
                 where sp.service_id = ? %s
                 order by f.sort_order, f.id
                """.formatted(publicOnly ? "and f.is_public" : ""), (rs, i) -> new ShopDtos.PortfolioBrief(
                rs.getLong("id"), rs.getLong("team_id"), rs.getString("title"), rs.getString("summary"),
                rs.getString("visibility"), rs.getBoolean("is_public")), serviceId);
    }

    /** 이 프로필의 포트폴리오 id 들 (서비스에 붙일 수 있는지 확인용) */
    public List<Long> portfolioIdsOf(Long profileId) {
        return jdbc.queryForList("select id from portfolios where profile_id = ?", Long.class, profileId);
    }

    // ── 저장 ────────────────────────────────────────────

    public Long insert(Long profileId, Fields f) {
        return jdbc.queryForObject("""
                insert into services (profile_id, title, category, description, thumbnail_url)
                values (?, ?, ?, ?, ?) returning id
                """, Long.class, profileId, f.title(), f.category(), f.description(), f.thumbnailUrl());
    }

    public void update(Long serviceId, Fields f) {
        jdbc.update("""
                update services set title = ?, category = ?, description = ?, thumbnail_url = ?, updated_at = now()
                 where id = ?
                """, f.title(), f.category(), f.description(), f.thumbnailUrl(), serviceId);
    }

    public record Fields(String title, String category, String description, String thumbnailUrl) {}

    /**
     * 패키지는 단(tier)마다 고쳐 쓰고, 빠진 단은 지워요.
     * (지우고 다시 넣지 않는 이유: 이미 구매한 계약이 패키지 id 를 가리키고 있어서)
     */
    /** 계약이 걸려 있는 패키지 단 (BASIC·STANDARD·PREMIUM). 이 단은 지우면 안 돼요 (계약이 패키지를 가리켜요) */
    public List<String> tiersInUse(Long serviceId) {
        return jdbc.queryForList("""
                select distinct k.tier from service_packages k join contracts c on c.package_id = k.id
                 where k.service_id = ?
                """, String.class, serviceId);
    }

    public void replacePackages(Long serviceId, List<ShopDtos.Package> packages) {
        for (ShopDtos.Package k : packages) {
            jdbc.update("""
                    insert into service_packages (service_id, tier, name, price, days, revisions, description, includes, milestones)
                    values (?, ?, ?, ?, ?, ?, ?, string_to_array(?, chr(31)), ?::jsonb)
                    on conflict (service_id, tier) do update
                       set name = excluded.name, price = excluded.price, days = excluded.days,
                           revisions = excluded.revisions, description = excluded.description, includes = excluded.includes,
                           milestones = excluded.milestones
                    """, serviceId, k.tier(), k.name(), k.price(), k.days(), k.revisions(), k.description(),
                    String.join(SEP, k.includes()), json.writeValueAsString(k.milestones() == null ? List.of() : k.milestones()));
        }
        String keep = String.join(",", packages.stream().map(ShopDtos.Package::tier).toList());
        jdbc.update("delete from service_packages where service_id = ? and not (tier = any(string_to_array(?, ',')))",
                serviceId, keep);
    }

    /** 옵션은 지우고 다시 넣어요 (구매한 계약에는 고른 옵션이 따로 적혀 있어요) */
    public void replaceOptions(Long serviceId, List<ShopDtos.Option> options) {
        jdbc.update("delete from service_options where service_id = ?", serviceId);
        int order = 0;
        for (ShopDtos.Option o : options) {
            jdbc.update("insert into service_options (service_id, title, price, extra_days, sort_order) values (?, ?, ?, ?, ?)",
                    serviceId, o.title(), o.price(), o.extraDays(), order++);
        }
    }

    public void replacePortfolios(Long serviceId, List<Long> portfolioIds) {
        jdbc.update("delete from service_portfolios where service_id = ?", serviceId);
        for (Long id : portfolioIds) {
            jdbc.update("insert into service_portfolios (service_id, portfolio_id) values (?, ?)", serviceId, id);
        }
    }

    public void setStatus(Long serviceId, String status) {
        jdbc.update("update services set status = ?, updated_at = now() where id = ?", status, serviceId);
    }

    // ── 행 → 모양 ───────────────────────────────────────

    private static ShopDtos.ServiceCard card(ResultSet rs, int i) throws SQLException {
        return new ShopDtos.ServiceCard(rs.getLong("id"), rs.getString("title"), rs.getString("category"),
                rs.getString("thumbnail_url"), rs.getString("status"), (Integer) rs.getObject("min_price"),
                rs.getLong("profile_id"), rs.getString("profile_name"), rs.getString("owner_type"),
                rs.getInt("verified_projects"), rs.getInt("review_count"), dbl(rs, "avg_rating"), rs.getInt("orders"),
                rs.getObject("created_at", OffsetDateTime.class), dbl(rs, "first_reply_minutes"),
                rs.getInt("repeat_clients"), rs.getString("avatar_url"), rs.getBoolean("is_new"),
                Math.round(rs.getDouble("popularity") * 10) / 10.0, rs.getLong("view_count"));
    }
}
