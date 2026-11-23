package com.socialapp.post.repository;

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
import com.socialapp.common.exception.ResourceNotFoundException;
import org.springframework.stereotype.Repository;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

@Repository
public class PlaceReadRepository {
    private final JdbcTemplate jdbc;
    private final String byId;
    private final String projection;
    private final String visiblePlaces;
    private final String secondaryCategories;
    private final String categoriesTable;
    private final String placesTable;
    private final NamedParameterJdbcTemplate namedJdbc;

    public PlaceReadRepository(JdbcTemplate jdbc, @Value("${spring.flyway.default-schema}") String schema) {
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
        String quotedSchema = "\"" + schema.replace("\"", "\"\"") + "\"";
        categoriesTable = quotedSchema + ".categories";
        placesTable = quotedSchema + ".places";
        secondaryCategories = quotedSchema + ".place_secondary_categories";
        projection = """
                select p.id, p.name, p.primary_category_id, p.business_status, p.record_status,
                       p.address, p.latitude, p.longitude,
                       (select c.name from %1$s c where c.id = p.primary_category_id) as primary_category_name,
                       array(select sc.category_id from %2$s sc
                             where sc.place_id = p.id order by sc.category_id) as secondary_ids,
                       array(select c.name from %2$s sc join %1$s c on c.id = sc.category_id
                             where sc.place_id = p.id order by sc.category_id) as secondary_names
                """.formatted(categoriesTable, secondaryCategories);
        visiblePlaces = " from " + placesTable + " p where p.record_status = 'ACTIVE'";
        byId = projection + visiblePlaces + " and p.id = ?";
    }

    public Optional<PlaceResponse> findVisibleById(String id) {
        return jdbc.query(byId, PLACE_MAPPER, id).stream().findFirst();
    }

    /**
     * Tìm Place đang hiển thị theo TÊN hoặc ĐỊA CHỈ. Mỗi từ khóa phải xuất hiện trong tên hoặc địa chỉ,
     * không phân biệt hoa/thường và dấu tiếng Việt. Không đọc nội dung SHARE/REVIEW.
     */
    public Page<PlaceResponse> searchVisible(List<String> keywords, String categoryId, PageRequest page) {
        var parameters = new MapSqlParameterSource().addValue("limit", page.getPageSize())
                .addValue("offset", page.getOffset());
        var from = new StringBuilder(" from ").append(placesTable).append(" p");
        var where = new StringBuilder(" where p.record_status = 'ACTIVE'");
        String order = " order by lower(p.name), p.id";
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

    public PlaceResponse update(String id, PlacePatchRequest patch) {
        // The service transaction holds this lock across primary and secondary category changes.
        String currentPrimary = jdbc.query("select p.primary_category_id" + visiblePlaces + " and p.id = ? for update",
                (rs, row) -> rs.getString(1), id).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Place not found"));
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
                return new PlaceResponse(rs.getString("id"), rs.getString("name"), primaryId, secondaryIds,
                        rs.getString("business_status"), rs.getString("record_status"),
                        new PlaceResponse.Location(rs.getString("address"), hasPin ? latitude : null, hasPin ? longitude : null),
                        new PlaceResponse.Category(primaryId, rs.getString("primary_category_name")), List.copyOf(secondary));
            } finally {
                categories.free();
                categoryNames.free();
            }
    };
}
