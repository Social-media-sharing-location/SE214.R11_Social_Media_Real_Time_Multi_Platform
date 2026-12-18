package com.socialapp.post.repository;

import com.socialapp.post.dto.AreaResponse;
import com.socialapp.post.dto.OutingVenueFacts;
import com.socialapp.post.dto.PlaceAttributesResponse;
import com.socialapp.post.dto.PlaceResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import com.socialapp.post.dto.PlacePatchRequest;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.ResourceNotFoundException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Repository
public class PlaceReadRepository {
    public static final int DEFAULT_MAX_ADVANTAGES = 5;
    public static final int DEFAULT_MAX_DISADVANTAGES = 2;

    private final JdbcTemplate jdbc;
    private final String byId;
    private final String projection;
    private final String visiblePlaces;
    private final String secondaryCategories;
    private final String categoriesTable;
    private final String areasTable;
    private final String placesTable;
    private final String postsTable;
    private final String attributeDefinitionsTable;
    private final String reviewAttributeAnswersTable;
    private final String placeAttributeSummaryTable;
    private final String ratingLateral;
    private final String liveAttributeQuery;
    private final String hasReviewQuery;
    private final String summaryAttributeQuery;
    private final NamedParameterJdbcTemplate namedJdbc;

    public record AttributeSummaryRow(
            String attributeId,
            String name,
            int respondents,
            BigDecimal averageScore,
            int positiveCount,
            int negativeCount
    ) {}

    public PlaceReadRepository(JdbcTemplate jdbc, @Value("${spring.flyway.default-schema}") String schema) {
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
        String quotedSchema = "\"" + schema.replace("\"", "\"\"") + "\"";
        categoriesTable = quotedSchema + ".categories";
        areasTable = quotedSchema + ".areas";
        placesTable = quotedSchema + ".places";
        secondaryCategories = quotedSchema + ".place_secondary_categories";
        postsTable = quotedSchema + ".posts";
        attributeDefinitionsTable = quotedSchema + ".attribute_definitions";
        reviewAttributeAnswersTable = quotedSchema + ".review_attribute_answers";
        placeAttributeSummaryTable = quotedSchema + ".place_attribute_summary";
        String reviewDataTable = quotedSchema + ".review_data";
        String communityRatingsTable = quotedSchema + ".community_ratings";
        String ratingSummaryTable = quotedSchema + ".place_rating_summary";
        ratingLateral = " " + """
                cross join lateral (
                    with live_reviews as (
                        select distinct on (rp.author_id collate "C")
                               rp.id, rd.author_score
                        from %1$s rp
                        join %2$s rd on rd.post_id = rp.id
                        where rp.place_id = p.id
                          and rp.post_type = 'REVIEW'
                          and rp.publish_status = 'PUBLISHED'
                          and rp.published_at is not null
                        order by rp.author_id collate "C", rp.published_at desc, rp.id collate "C" desc
                    ),
                    scored as (
                        select (1.0::float8 + ln(1.0::float8 + cr.n::float8) / ln(2.0::float8)) as w,
                               case when cr.n = 0 or cr.avg_score is null
                                    then lr.author_score::float8
                                    else 0.5::float8 * lr.author_score::float8 + 0.5::float8 * cr.avg_score
                               end as p_score
                        from live_reviews lr
                        cross join lateral (
                            select count(*) as n, avg(c.score)::float8 as avg_score
                            from %3$s c
                            where c.review_post_id = lr.id
                        ) cr
                    ),
                    live_agg as (
                        select count(*)::int as review_count,
                               case when count(*) = 0 then null::float8
                                    else (floor(((sum(w * p_score) / sum(w)) * 10000.0::float8) + 0.5::float8) / 10000.0::float8)::float8
                               end as rating
                        from scored
                    )
                    select case
                               when la.review_count > 0 then la.rating
                               when exists (select 1 from %1$s rp2 where rp2.place_id = p.id and rp2.post_type = 'REVIEW') then null::float8
                               when prs.review_count > 0 and prs.rating is not null then prs.rating::float8
                               else null::float8
                           end as effective_rating,
                           case
                               when la.review_count > 0 then la.review_count
                               when exists (select 1 from %1$s rp2 where rp2.place_id = p.id and rp2.post_type = 'REVIEW') then 0
                               when prs.review_count > 0 and prs.rating is not null then prs.review_count
                               else 0
                           end as effective_review_count
                    from live_agg la
                    left join %4$s prs on prs.place_id = p.id
                ) rs\s""".formatted(postsTable, reviewDataTable, communityRatingsTable, ratingSummaryTable);
        projection = """
                select p.id, p.name, p.primary_category_id, p.business_status, p.record_status,
                       p.merged_into_place_id, p.relocated_to_place_id,
                       p.address, p.latitude, p.longitude,
                       (select c.name from %1$s c where c.id = p.primary_category_id) as primary_category_name,
                       array(select sc.category_id from %2$s sc
                             where sc.place_id = p.id order by sc.category_id) as secondary_ids,
                       array(select c.name from %2$s sc join %1$s c on c.id = sc.category_id
                             where sc.place_id = p.id order by sc.category_id) as secondary_names,
                       rs.effective_rating, rs.effective_review_count,
                       p.price_level, p.area_id, a.name as area_name, a.city as area_city,
                       p.cover_image_url,
                       p.capacity, p.wheelchair_accessible, p.max_spend_per_person
                """.formatted(categoriesTable, secondaryCategories);
        visiblePlaces = " from " + placesTable + " p where p.record_status = 'ACTIVE'";
        byId = projection + " from " + placesTable + " p" + ratingLateral
                + " left join " + areasTable + " a on a.id = p.area_id"
                + " where p.id = ? and (p.record_status = 'ACTIVE' or p.merged_into_place_id is not null"
                + " or p.relocated_to_place_id is not null)";
        liveAttributeQuery = """
                with effective as (
                    select distinct on (p.author_id collate "C", a.attribute_id collate "C")
                           a.attribute_id,
                           a.score
                    from %1$s.posts p
                    join %1$s.review_attribute_answers a on a.review_post_id = p.id
                    where p.place_id = ?
                      and p.post_type = 'REVIEW'
                      and p.publish_status = 'PUBLISHED'
                      and p.published_at is not null
                    order by p.author_id collate "C", a.attribute_id collate "C", p.published_at desc, p.id collate "C" desc
                )
                select e.attribute_id,
                       ad.name,
                       count(*)::int as respondents,
                       avg(e.score::numeric) as average_score,
                       count(*) filter (where e.score >= 4)::int as positive_count,
                       count(*) filter (where e.score <= 2)::int as negative_count
                from effective e
                join %1$s.attribute_definitions ad on ad.id = e.attribute_id
                group by e.attribute_id, ad.name
                order by e.attribute_id
                """.formatted(quotedSchema);
        hasReviewQuery = "select exists(select 1 from " + postsTable + " rp where rp.place_id = ? and rp.post_type = 'REVIEW')";
        summaryAttributeQuery = """
                select s.attribute_id, ad.name, s.respondents, s.average_score, s.positive_count, s.negative_count
                from %1$s.place_attribute_summary s
                join %1$s.attribute_definitions ad on ad.id = s.attribute_id
                where s.place_id = ?
                  and s.respondents > 0
                order by s.attribute_id
                """.formatted(quotedSchema);
    }

    public Optional<PlaceResponse> findVisibleById(String id) {
        return jdbc.query(byId, PLACE_MAPPER, id).stream().findFirst();
    }

    /**
     * SE214-33 (FR-15, FR-16, BR-41..BR-43, D-02, D-05): classifies effective Place attribute answers
     * (at most one answer per author per attribute, taken from that author's latest PUBLISHED REVIEW
     * answering the attribute) strictly at {@code > 50%} positive ({@code advantages}) or {@code > 50%}
     * negative ({@code disadvantages}). Exact 50% and neutral attributes stay hidden in both views.
     */
    public PlaceAttributesResponse attributes(String placeId, boolean expanded) {
        List<AttributeSummaryRow> rows = jdbc.query(liveAttributeQuery, ATTRIBUTE_ROW_MAPPER, placeId);
        if (rows.isEmpty() && !Boolean.TRUE.equals(jdbc.queryForObject(hasReviewQuery, Boolean.class, placeId))) {
            rows = jdbc.query(summaryAttributeQuery, ATTRIBUTE_ROW_MAPPER, placeId);
        }
        return classifyAttributes(placeId, rows, expanded);
    }

    public static PlaceAttributesResponse classifyAttributes(
            String placeId, List<AttributeSummaryRow> rows, boolean expanded) {
        List<AttributeSummaryRow> pros = new ArrayList<>();
        List<AttributeSummaryRow> cons = new ArrayList<>();
        for (AttributeSummaryRow row : rows) {
            if (row == null || row.respondents() <= 0 || row.averageScore() == null) {
                continue;
            }
            if (row.positiveCount() * 2 > row.respondents()) {
                pros.add(row);
            } else if (row.negativeCount() * 2 > row.respondents()) {
                cons.add(row);
            }
        }
        pros.sort((a, b) -> {
            int byCount = Integer.compare(b.positiveCount(), a.positiveCount());
            if (byCount != 0) return byCount;
            int byRatio = Long.compare(
                    (long) b.positiveCount() * a.respondents(),
                    (long) a.positiveCount() * b.respondents());
            if (byRatio != 0) return byRatio;
            int byScore = b.averageScore().compareTo(a.averageScore());
            if (byScore != 0) return byScore;
            return a.attributeId().compareTo(b.attributeId());
        });
        cons.sort((a, b) -> {
            int byCount = Integer.compare(b.negativeCount(), a.negativeCount());
            if (byCount != 0) return byCount;
            int byRatio = Long.compare(
                    (long) b.negativeCount() * a.respondents(),
                    (long) a.negativeCount() * b.respondents());
            if (byRatio != 0) return byRatio;
            int byScore = a.averageScore().compareTo(b.averageScore());
            if (byScore != 0) return byScore;
            return a.attributeId().compareTo(b.attributeId());
        });

        boolean hasMore = !expanded
                && (pros.size() > DEFAULT_MAX_ADVANTAGES || cons.size() > DEFAULT_MAX_DISADVANTAGES);
        List<AttributeSummaryRow> selectedPros = expanded
                ? pros
                : pros.subList(0, Math.min(pros.size(), DEFAULT_MAX_ADVANTAGES));
        List<AttributeSummaryRow> selectedCons = expanded
                ? cons
                : cons.subList(0, Math.min(cons.size(), DEFAULT_MAX_DISADVANTAGES));

        List<PlaceAttributesResponse.AttributeResult> advantages = selectedPros.stream()
                .map(row -> PlaceAttributesResponse.AttributeResult.advantage(
                        row.attributeId(),
                        row.name(),
                        row.averageScore().setScale(4, RoundingMode.HALF_UP).doubleValue(),
                        row.respondents(),
                        ratio(row.positiveCount(), row.respondents())))
                .toList();
        List<PlaceAttributesResponse.AttributeResult> disadvantages = selectedCons.stream()
                .map(row -> PlaceAttributesResponse.AttributeResult.disadvantage(
                        row.attributeId(),
                        row.name(),
                        row.averageScore().setScale(4, RoundingMode.HALF_UP).doubleValue(),
                        row.respondents(),
                        ratio(row.negativeCount(), row.respondents())))
                .toList();
        return new PlaceAttributesResponse(placeId, advantages, disadvantages, hasMore);
    }

    private static double ratio(int count, int respondents) {
        return BigDecimal.valueOf(count)
                .divide(BigDecimal.valueOf(respondents), 4, RoundingMode.HALF_UP)
                .doubleValue();
    }

    private static final RowMapper<AttributeSummaryRow> ATTRIBUTE_ROW_MAPPER = (rs, row) -> new AttributeSummaryRow(
            rs.getString("attribute_id"),
            rs.getString("name"),
            rs.getInt("respondents"),
            rs.getBigDecimal("average_score"),
            rs.getInt("positive_count"),
            rs.getInt("negative_count")
    );

    public List<AreaResponse> findAllAreas() {
        return jdbc.query(
                "select id, name, city from " + areasTable + " order by display_order, id",
                (rs, row) -> new AreaResponse(rs.getString("id"), rs.getString("name"), rs.getString("city")));
    }

    public Set<String> findExistingAttributeIds(Collection<String> attributeIds) {
        return findExistingIds(attributeDefinitionsTable, attributeIds);
    }

    public Set<String> findExistingAreaIds(Collection<String> areaIds) {
        return findExistingIds(areasTable, areaIds);
    }

    private Set<String> findExistingIds(String table, Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return Set.of();
        }
        var found = namedJdbc.queryForList(
                "select id from " + table + " where id in (:ids)",
                new MapSqlParameterSource("ids", new LinkedHashSet<>(ids)),
                String.class);
        return Set.copyOf(new LinkedHashSet<>(found));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<PlaceResponse> searchVisible(List<String> keywords, String categoryId, PageRequest page) {
        return searchVisible(keywords, categoryId, null, List.of(), null, List.of(), List.of(), page);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<PlaceResponse> searchVisible(List<String> keywords, String categoryId, Double minRating, PageRequest page) {
        return searchVisible(keywords, categoryId, minRating, List.of(), null, List.of(), List.of(), page);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<PlaceResponse> searchVisible(
            List<String> keywords,
            String categoryId,
            Double minRating,
            List<String> attributeIds,
            List<String> allowedPlaceIds,
            PageRequest page) {
        return searchVisible(keywords, categoryId, minRating, attributeIds, allowedPlaceIds, List.of(), List.of(), page);
    }

    /**
     * Tìm Place đang hiển thị theo TÊN, ĐỊA CHỈ, danh mục, điểm tối thiểu, thuộc tính ưu điểm (&gt;50% tích cực),
     * danh sách Place khớp tiện ích, mức giá hoặc khu vực. Mỗi từ khóa phải xuất hiện trong tên hoặc địa chỉ,
     * không phân biệt hoa/thường và dấu tiếng Việt. Không đọc nội dung SHARE/REVIEW.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<PlaceResponse> searchVisible(
            List<String> keywords,
            String categoryId,
            Double minRating,
            List<String> attributeIds,
            List<String> allowedPlaceIds,
            List<String> priceLevels,
            List<String> areaIds,
            PageRequest page) {
        if (allowedPlaceIds != null && allowedPlaceIds.isEmpty()) {
            return new PageImpl<>(List.of(), page, 0);
        }
        var parameters = new MapSqlParameterSource().addValue("limit", page.getPageSize())
                .addValue("offset", page.getOffset());
        var from = new StringBuilder(" from ").append(placesTable).append(" p").append(ratingLateral)
                .append(" left join ").append(areasTable).append(" a on a.id = p.area_id");
        var where = new StringBuilder(" where p.record_status = 'ACTIVE'");
        String order = minRating != null
                ? " order by rs.effective_rating desc, lower(p.name), p.id"
                : " order by lower(p.name), p.id";
        if (!keywords.isEmpty()) {
            from.append(" cross join lateral (select ").append(fold("p.name")).append(" as folded_name, ")
                    .append(fold("coalesce(p.address, '')")).append(" as folded_address) f");
            for (int i = 0; i < keywords.size(); i++) {
                // strpos so khớp nguyên văn: %, _ và dấu \ không phải ký tự đại diện như LIKE.
                where.append(" and strpos(f.folded_name || ' ' || f.folded_address, ")
                        .append(fold("cast(:k" + i + " as text)")).append(") > 0");
                parameters.addValue("k" + i, keywords.get(i));
            }
            String phrase = fold("cast(:phrase as text)");
            parameters.addValue("phrase", String.join(" ", keywords));
            order = " order by case when f.folded_name = " + phrase + " then 0"
                    + " when starts_with(f.folded_name, " + phrase + ") then 1"
                    + " when strpos(f.folded_name, " + phrase + ") > 0 then 2"
                    + " when strpos(f.folded_address, " + phrase + ") > 0 then 3 else 4 end, lower(p.name), p.id";
        }
        if (categoryId != null) {
            where.append(" and (p.primary_category_id = :categoryId or exists (select 1 from ")
                    .append(secondaryCategories)
                    .append(" pc where pc.place_id = p.id and pc.category_id = :categoryId))");
            parameters.addValue("categoryId", categoryId);
        }
        if (minRating != null) {
            where.append(" and rs.effective_rating is not null and rs.effective_rating >= :minRating");
            parameters.addValue("minRating", minRating);
        }
        if (attributeIds != null && !attributeIds.isEmpty()) {
            List<String> uniqueAttributeIds = List.copyOf(new LinkedHashSet<>(attributeIds));
            where.append(" ").append("""
                    and (
                        case
                            when exists (
                                select 1 from %1$s rp_attr
                                where rp_attr.place_id = p.id
                                  and rp_attr.post_type = 'REVIEW'
                            ) then (
                                select count(*)
                                from (
                                    select e.attribute_id
                                    from (
                                        select distinct on (rp.author_id collate "C", a.attribute_id collate "C")
                                               a.attribute_id,
                                               a.score
                                        from %1$s rp
                                        join %2$s a on a.review_post_id = rp.id
                                        where rp.place_id = p.id
                                          and rp.post_type = 'REVIEW'
                                          and rp.publish_status = 'PUBLISHED'
                                          and rp.published_at is not null
                                          and a.attribute_id in (:attributeIds)
                                        order by rp.author_id collate "C", a.attribute_id collate "C", rp.published_at desc, rp.id collate "C" desc
                                    ) e
                                    group by e.attribute_id
                                    having count(*) filter (where e.score >= 4) * 2 > count(*)
                                ) matched_live_attrs
                            ) = :attributeCount
                            else (
                                select count(distinct s.attribute_id)
                                from %3$s s
                                where s.place_id = p.id
                                  and s.attribute_id in (:attributeIds)
                                  and s.respondents > 0
                                  and s.average_score is not null
                                  and s.positive_count::bigint * 2 > s.respondents
                            ) = :attributeCount
                        end
                    )""".formatted(postsTable, reviewAttributeAnswersTable, placeAttributeSummaryTable));
            parameters.addValue("attributeIds", uniqueAttributeIds);
            parameters.addValue("attributeCount", uniqueAttributeIds.size());
        }
        if (allowedPlaceIds != null) {
            where.append(" and p.id in (:allowedPlaceIds)");
            parameters.addValue("allowedPlaceIds", List.copyOf(new LinkedHashSet<>(allowedPlaceIds)));
        }
        if (priceLevels != null && !priceLevels.isEmpty()) {
            where.append(" and p.price_level in (:priceLevels)");
            parameters.addValue("priceLevels", List.copyOf(new LinkedHashSet<>(priceLevels)));
        }
        if (areaIds != null && !areaIds.isEmpty()) {
            where.append(" and p.area_id in (:areaIds)");
            parameters.addValue("areaIds", List.copyOf(new LinkedHashSet<>(areaIds)));
        }
        long total = namedJdbc.queryForObject("select count(*)" + from + where, parameters, Long.class);
        var content = namedJdbc.query(projection + from + where + order + " limit :limit offset :offset",
                parameters, PLACE_MAPPER);
        return new PageImpl<>(content, page, total);
    }

    /** Chữ thường, NFC và bỏ dấu tiếng Việt; dùng chung cho dữ liệu Place và từ khóa để hai phía khớp nhất quán. */
    static String fold(String sqlExpression) {
        return "translate(lower(normalize(" + sqlExpression + ", NFC)), '" + ACCENTED + "', '" + UNACCENTED + "')";
    }

    private static final String ACCENTED;
    private static final String UNACCENTED;

    static {
        String[][] groups = {
                {"a", "àáảãạăằắẳẵặâầấẩẫậ"}, {"e", "èéẻẽẹêềếểễệ"}, {"i", "ìíỉĩị"},
                {"o", "òóỏõọôồốổỗộơờớởỡợ"}, {"u", "ùúủũụưừứửữự"}, {"y", "ỳýỷỹỵ"}, {"d", "đ"}};
        var accented = new StringBuilder();
        var plain = new StringBuilder();
        for (String[] group : groups) {
            // Gồm cả chữ hoa để vẫn đúng khi lower() của database chỉ xử lý ASCII (collation "C").
            String marks = group[1] + group[1].toUpperCase(java.util.Locale.ROOT);
            accented.append(marks);
            plain.append(group[0].repeat(marks.length()));
        }
        ACCENTED = accented.toString();
        UNACCENTED = plain.toString();
    }

    public void replaceOutingFacts(String id, OutingVenueFacts facts) {
        int changed = jdbc.update("update " + placesTable
                + " set capacity = ?, wheelchair_accessible = ?, max_spend_per_person = ?, updated_at = current_timestamp"
                + " where id = ? and record_status = 'ACTIVE' and merged_into_place_id is null",
                facts.capacity(), facts.wheelchairAccessible(), facts.maxSpendPerPerson(), id);
        if (changed == 0) throw new ResourceNotFoundException("Place not found");
    }

    public PlaceResponse update(String id, PlacePatchRequest patch) {
        // The service transaction holds this lock across primary and secondary category changes.
        var current = jdbc.query("select p.primary_category_id, p.business_status" + visiblePlaces + " and p.id = ? for update",
                (rs, row) -> new String[]{rs.getString(1), rs.getString(2)}, id).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Place not found"));
        if ("RELOCATED".equals(current[1])) {
            throw new ConflictException("PLACE_STATE_CONFLICT", "Relocated Place cannot be modified");
        }
        String currentPrimary = current[0];
        var categories = patch.secondaryCategoryIds();
        var categoryIds = new java.util.LinkedHashSet<String>();
        if (patch.primaryCategoryId() != null) categoryIds.add(patch.primaryCategoryId());
        String effectivePrimary = patch.primaryCategoryId() == null ? currentPrimary : patch.primaryCategoryId();
        var effectiveSecondary = categories;
        if (effectiveSecondary == null) {
            effectiveSecondary = jdbc.query("select category_id from " + secondaryCategories + " where place_id = ?",
                    (rs, row) -> rs.getString(1), id);
        }
        if (new java.util.HashSet<>(effectiveSecondary).size() != effectiveSecondary.size()
                || effectiveSecondary.contains(effectivePrimary)) {
            throw new BadRequestException("Secondary category IDs must be unique and must differ from the primary category");
        }
        categoryIds.addAll(effectiveSecondary);
        if (!categoryIds.isEmpty()) {
            Integer found = namedJdbc.queryForObject("select count(*) from " + categoriesTable + " where id in (:ids)",
                    new MapSqlParameterSource("ids", categoryIds), Integer.class);
            if (found == null || found != categoryIds.size()) throw new BadRequestException("Unknown category ID");
        }
        if (!patch.clearAreaId() && patch.areaId() != null && findExistingAreaIds(List.of(patch.areaId())).isEmpty()) {
            throw new BadRequestException("Unknown area ID");
        }
        var changes = new java.util.ArrayList<String>();
        var values = new java.util.ArrayList<Object>();
        if (patch.name() != null) { changes.add("name = ?"); values.add(patch.name().strip()); }
        if (patch.primaryCategoryId() != null) { changes.add("primary_category_id = ?"); values.add(patch.primaryCategoryId()); }
        if (patch.businessStatus() != null) { changes.add("business_status = ?"); values.add(patch.businessStatus()); }
        if (patch.location() != null) {
            changes.add("address = ?"); values.add(patch.location().address().strip());
            changes.add("latitude = ?"); values.add(patch.location().latitude());
            changes.add("longitude = ?"); values.add(patch.location().longitude());
        }
        if (patch.clearPriceLevel()) {
            changes.add("price_level = null");
        } else if (patch.priceLevel() != null) {
            changes.add("price_level = ?");
            values.add(patch.priceLevel());
        }
        if (patch.clearAreaId()) {
            changes.add("area_id = null");
        } else if (patch.areaId() != null) {
            changes.add("area_id = ?");
            values.add(patch.areaId());
        }
        changes.add("updated_at = current_timestamp");
        values.add(id);
        jdbc.update("update " + placesTable + " set " + String.join(", ", changes) + " where id = ?", values.toArray());
        if (categories != null) {
            jdbc.update("delete from " + secondaryCategories + " where place_id = ?", id);
            for (String category : categories) jdbc.update("insert into " + secondaryCategories + "(place_id, category_id) values (?, ?)", id, category);
        }
        return findVisibleById(id).orElseThrow(() -> new ResourceNotFoundException("Place not found"));
    }

    private static final RowMapper<PlaceResponse> PLACE_MAPPER = (rs, row) -> {
            var categories = rs.getArray("secondary_ids");
            var categoryNames = rs.getArray("secondary_names");
            try {
                var latitude = rs.getObject("latitude", Double.class);
                var longitude = rs.getObject("longitude", Double.class);
                boolean hasPin = latitude != null && longitude != null;
                var secondaryIds = List.copyOf(Arrays.asList((String[]) categories.getArray()));
                var secondaryNames = (String[]) categoryNames.getArray();
                var secondary = new java.util.ArrayList<PlaceResponse.Category>(secondaryIds.size());
                for (int i = 0; i < secondaryIds.size(); i++) {
                    secondary.add(new PlaceResponse.Category(secondaryIds.get(i), secondaryNames[i]));
                }
                String primaryId = rs.getString("primary_category_id");
                String areaId = rs.getString("area_id");
                PlaceResponse.Area area = areaId == null
                        ? null
                        : new PlaceResponse.Area(areaId, rs.getString("area_name"), rs.getString("area_city"));
                OutingVenueFacts outingFacts = new OutingVenueFacts(
                        rs.getObject("capacity", Integer.class),
                        rs.getObject("wheelchair_accessible", Boolean.class),
                        rs.getObject("max_spend_per_person", Integer.class));
                return new PlaceResponse(rs.getString("id"), rs.getString("name"), primaryId, secondaryIds,
                        rs.getString("business_status"), rs.getString("record_status"),
                        new PlaceResponse.Location(rs.getString("address"), hasPin ? latitude : null, hasPin ? longitude : null),
                        new PlaceResponse.Category(primaryId, rs.getString("primary_category_name")), List.copyOf(secondary),
                        rs.getObject("effective_rating", Double.class), rs.getInt("effective_review_count"),
                        rs.getString("merged_into_place_id"), rs.getString("relocated_to_place_id"),
                        rs.getString("price_level"), area, rs.getString("cover_image_url"), outingFacts);
            } finally {
                categories.free();
                categoryNames.free();
            }
    };
}
