package com.socialapp.post.proposal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.security.CurrentUserContext;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ProposalService {
    private final JdbcTemplate jdbc;
    private final ProposalMediaClient media;
    private final ObjectMapper mapper;
    private final PlatformTransactionManager transactionManager;

    public ProposalView create(ProposalRequest request, String key) {
        String actor = actor();
        if (key == null || key.isBlank() || key.length() > 128)
            throw failure(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Idempotency-Key phải dài 1–128 ký tự");
        validate(request);
        String payload = fingerprint(request);
        // A committed replay never needs media-service. The write transaction checks again
        // after locking, so concurrent first submissions still create exactly one proposal.
        var previous = jdbc.queryForList("select request_hash,response_body from post_idempotency where actor_id=? and operation=? and request_key=?",
                actor, "create-proposal", key);
        if (!previous.isEmpty()) {
            var replay = cached(previous.get(0), payload);
            if (replay != null) return replay;
        }
        String coverImageUrl = checkImages(request, actor);
        return new TransactionTemplate(transactionManager).execute(status -> persist(request, key, actor, payload, coverImageUrl));
    }

    private ProposalView persist(ProposalRequest request, String key, String actor, String payload, String coverImageUrl) {
        // Serialize concurrent retries through the existing actor/operation/key primary key.
        jdbc.update("insert into post_idempotency(actor_id,operation,request_key,request_hash) values (?,?,?,?) on conflict do nothing",
                actor, "create-proposal", key, payload);
        var replay = jdbc.queryForMap("select request_hash,response_body from post_idempotency where actor_id=? and operation=? and request_key=? for update",
                actor, "create-proposal", key);
        var cached = cached(replay, payload);
        if (cached != null) return cached;
        checkCategory(request.primaryCategoryId());
        if (request.secondaryCategoryIds() != null) request.secondaryCategoryIds().forEach(this::checkCategory);
        String id = UUID.randomUUID().toString();
        jdbc.update("insert into place_proposals(id,proposer_id,name,primary_category_id,address,latitude,longitude,cover_image_url,status) values (?,?,?,?,?,?,?,?,'PENDING')",
                id, actor, request.name().trim(), request.primaryCategoryId(), request.address() == null ? null : request.address().trim(), request.latitude(), request.longitude(), coverImageUrl);
        for (String imageId : request.imageIds()) jdbc.update("insert into proposal_images(proposal_id,media_id) values (?,?)", id, imageId);
        if (request.secondaryCategoryIds() != null) for (String category : request.secondaryCategoryIds())
            jdbc.update("insert into place_proposal_secondary_categories(proposal_id,category_id) values (?,?)", id, category);
        ProposalView result = get(id);
        jdbc.update("update post_idempotency set response_status=201,response_body=cast(? as jsonb) where actor_id=? and operation=? and request_key=?",
                json(result), actor, "create-proposal", key);
        return result;
    }

    private ProposalView cached(Map<String, Object> row, String payload) {
        if (!payload.equals(row.get("request_hash")))
            throw failure(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "Khóa đã dùng cho dữ liệu khác");
        if (row.get("response_body") == null) return null;
        try { return mapper.readValue(row.get("response_body").toString(), ProposalView.class); }
        catch (JsonProcessingException ex) { throw new IllegalStateException(ex); }
    }

    private String checkImages(ProposalRequest request, String actor) {
        String coverImageUrl = null;
        for (int i = 0; i < request.imageIds().size(); i++) {
            String imageId = request.imageIds().get(i);
            ProposalMediaClient.Media image;
            try {
                var response = media.get(imageId);
                image = response != null && response.success() ? response.data() : null;
            } catch (FeignException.NotFound ex) {
                throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_MEDIA", "Ảnh không tồn tại");
            } catch (RuntimeException ex) {
                for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
                    if (cause instanceof FeignException f && f.status() == 404)
                        throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_MEDIA", "Ảnh không tồn tại");
                }
                throw failure(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_UNAVAILABLE", "Chưa xác minh được ảnh, vui lòng thử lại");
            }
            if (image == null || !imageId.equals(image.id()) || !Set.of("image/jpeg", "image/png", "image/gif", "image/webp").contains(Objects.toString(image.contentType(), "")))
                throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_MEDIA", "Đề xuất chỉ nhận ảnh đã tải lên hợp lệ");
            if (!actor.equals(image.ownerId()))
                throw failure(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền sử dụng ảnh này");
            if (i == 0) {
                coverImageUrl = normalizeCoverImageUrl(image.url());
            }
        }
        return coverImageUrl;
    }

    private static String normalizeCoverImageUrl(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > 2048) return null;
        if (trimmed.startsWith("/api/media/") || trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
            return trimmed;
        }
        return null;
    }

    @Transactional(readOnly = true)
    public ProposalView get(String id) {
        String actor = actor();
        var rows = jdbc.query("select * from place_proposals where id=?", (rs, n) -> {
            if (!admin() && !actor.equals(rs.getString("proposer_id"))) throw missing();
            return view(rs);
        }, id);
        if (rows.isEmpty()) throw missing();
        return details(rows).get(0);
    }

    @Transactional(readOnly = true)
    public List<ProposalView> mine(String status, int page, int size) {
        String actor = actor();
        if (page < 0 || size < 1 || size > 100) {
            throw failure(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Phân trang không hợp lệ");
        }
        String normalizedStatus = null;
        if (status != null && !status.isBlank()) {
            normalizedStatus = status.trim().toUpperCase(Locale.ROOT);
            if (!Set.of("PENDING", "APPROVED", "REJECTED").contains(normalizedStatus)) {
                throw failure(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Trạng thái đề xuất không hợp lệ");
            }
        }
        List<ProposalView> rows = normalizedStatus == null
                ? jdbc.query("select * from place_proposals where proposer_id=? order by created_at desc, id desc limit ? offset ?",
                        (rs, n) -> view(rs), actor, size, (long) page * size)
                : jdbc.query("select * from place_proposals where proposer_id=? and status=? order by created_at desc, id desc limit ? offset ?",
                        (rs, n) -> view(rs), actor, normalizedStatus, size, (long) page * size);
        return details(rows);
    }

    @Transactional(readOnly = true)
    public List<ProposalView> pending(int page, int size) {
        actor();
        if (!admin()) throw failure(HttpStatus.FORBIDDEN, "FORBIDDEN", "Chỉ Admin được xem hàng chờ");
        if (page < 0 || size < 1 || size > 100) throw failure(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Phân trang không hợp lệ");
        return details(jdbc.query("select * from place_proposals where status='PENDING' order by created_at,id limit ? offset ?",
                (rs, n) -> view(rs), size, (long)page * size));
    }

    private ProposalView view(ResultSet rs) throws SQLException {
        String id = rs.getString("id");
        return new ProposalView(id, rs.getString("status"), rs.getString("name"), rs.getString("primary_category_id"),
                List.of(), List.of(),
                rs.getString("address"), (Double)rs.getObject("latitude"), (Double)rs.getObject("longitude"),
                rs.getTimestamp("created_at").toInstant(), rs.getString("place_id"), rs.getString("rejection_reason"));
    }
    private List<ProposalView> details(List<ProposalView> rows) {
        if (rows.isEmpty()) return rows;
        var ids = rows.stream().map(ProposalView::id).toList();
        var categories = children("place_proposal_secondary_categories", "category_id", ids);
        var images = children("proposal_images", "media_id", ids);
        return rows.stream().map(row -> new ProposalView(row.id(), row.status(), row.name(), row.primaryCategoryId(),
                categories.getOrDefault(row.id(), List.of()), images.getOrDefault(row.id(), List.of()),
                row.address(), row.latitude(), row.longitude(), row.createdAt(), row.placeId(), row.rejectionReason())).toList();
    }
    private Map<String, List<String>> children(String table, String column, List<String> ids) {
        var result = new HashMap<String, List<String>>();
        new NamedParameterJdbcTemplate(jdbc).query("select proposal_id," + column + " from " + table
                + " where proposal_id in (:ids) order by proposal_id," + column, Map.of("ids", ids),
                (RowCallbackHandler) rs -> result.computeIfAbsent(rs.getString(1), key -> new ArrayList<>()).add(rs.getString(2)));
        return result;
    }
    private static final Set<String> TRIVIAL_GIBBERISH_ADDRESSES = Set.of(
            "asdfg", "asdfgh", "asdfghj", "asdfghjkl",
            "qwerty", "qwertyu", "qwertyuiop",
            "zxcvb", "zxcvbn", "zxcvbnm",
            "abcde", "abcdef", "abcdefg",
            "test1", "testing", "sample", "unknown"
    );

    static boolean isPlausibleAddress(String address) {
        if (address == null) {
            return false;
        }
        String trimmed = address.trim();
        int codePointLen = trimmed.codePointCount(0, trimmed.length());
        if (codePointLen < 5 || codePointLen > 2000) {
            return false;
        }
        int letters = 0;
        int nonWhitespace = 0;
        int symbolCount = 0;
        Set<Integer> distinctLetters = new HashSet<>();
        Set<Integer> distinctNonWhitespace = new HashSet<>();
        int prevCp = -1;
        int runLength = 0;
        for (int i = 0; i < trimmed.length(); ) {
            int cp = trimmed.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isISOControl(cp)) {
                return false;
            }
            if (Character.isWhitespace(cp)) {
                prevCp = -1;
                runLength = 0;
                continue;
            }
            nonWhitespace++;
            int lowerCp = Character.toLowerCase(cp);
            distinctNonWhitespace.add(lowerCp);
            if (lowerCp == prevCp) {
                runLength++;
                if (runLength >= 4 && !Character.isDigit(cp)) {
                    return false;
                }
            } else {
                prevCp = lowerCp;
                runLength = 1;
            }
            if (Character.isLetter(cp)) {
                letters++;
                distinctLetters.add(lowerCp);
            } else if (!Character.isDigit(cp)
                    && cp != ',' && cp != '.' && cp != '-' && cp != '/' && cp != '#'
                    && cp != '(' && cp != ')' && cp != '\'' && cp != '&') {
                symbolCount++;
            }
        }
        if (letters < 2 || distinctLetters.size() < 2 || distinctNonWhitespace.size() < 2) {
            return false;
        }
        if (symbolCount * 2 >= nonWhitespace) {
            return false;
        }
        return !TRIVIAL_GIBBERISH_ADDRESSES.contains(trimmed.toLowerCase(Locale.ROOT));
    }

    private void validate(ProposalRequest r) {
        if (r == null || blank(r.name()) || r.name().trim().length() > 255 || blank(r.primaryCategoryId()) || r.imageIds() == null || r.imageIds().isEmpty() || r.imageIds().size() > 20 || !uniqueIds(r.imageIds())
                || r.secondaryCategoryIds() != null && !uniqueIds(r.secondaryCategoryIds()))
            throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_PROPOSAL", "Cần tên, lĩnh vực và 1–20 ảnh hợp lệ không trùng");
        if (r.secondaryCategoryIds() != null && r.secondaryCategoryIds().contains(r.primaryCategoryId()))
            throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_CATEGORY", "Lĩnh vực phụ không được trùng lĩnh vực chính");
        boolean lat = r.latitude() != null, lon = r.longitude() != null;
        if (lat != lon || lat && (!Double.isFinite(r.latitude()) || !Double.isFinite(r.longitude()) || Math.abs(r.latitude()) > 90 || Math.abs(r.longitude()) > 180))
            throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_LOCATION", "Cần địa chỉ hoặc cặp tọa độ hợp lệ");
        if (r.address() == null && !lat)
            throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_LOCATION", "Cần địa chỉ hoặc cặp tọa độ hợp lệ");
        if (r.address() != null && !isPlausibleAddress(r.address()))
            throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_LOCATION", "Địa chỉ phải có ít nhất 5 ký tự, chứa ít nhất 2 chữ cái hợp lệ và không phải chuỗi vô nghĩa");
    }
    private boolean uniqueIds(List<String> ids) { return ids.stream().noneMatch(this::blank) && new HashSet<>(ids).size() == ids.size(); }
    private boolean blank(String s) { return s == null || s.isBlank(); }
    private void checkCategory(String id) {
        if (jdbc.queryForObject("select count(*) from categories where id=?", Integer.class, id) == 0)
            throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_CATEGORY", "Lĩnh vực không tồn tại");
    }
    private String actor() {
        String id = CurrentUserContext.getUserId();
        if (blank(id)) throw failure(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Yêu cầu đăng nhập");
        return id;
    }
    private boolean admin() { return CurrentUserContext.hasAdminRole(); }
    private ProposalFailure missing() { return failure(HttpStatus.NOT_FOUND, "PROPOSAL_NOT_FOUND", "Không tìm thấy đề xuất"); }
    private ProposalFailure failure(HttpStatus status, String code, String message) { return new ProposalFailure(status, code, message); }
    private String fingerprint(ProposalRequest request) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(json(request).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException ex) { throw new IllegalStateException(ex); }
    }
}
