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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ProposalService {
    private final JdbcTemplate jdbc;
    private final ProposalMediaClient media;
    private final ObjectMapper mapper;

    @Transactional
    public ProposalView create(ProposalRequest request, String key) {
        String actor = actor();
        if (key == null || key.isBlank() || key.length() > 128)
            throw failure(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Idempotency-Key phải dài 1–128 ký tự");
        validate(request);
        String payload = fingerprint(request);
        // Serialize concurrent retries through the existing actor/operation/key primary key.
        jdbc.update("insert into post_idempotency(actor_id,operation,request_key,request_hash) values (?,?,?,?) on conflict do nothing",
                actor, "create-proposal", key, payload);
        var replay = jdbc.queryForMap("select request_hash,response_body from post_idempotency where actor_id=? and operation=? and request_key=? for update",
                actor, "create-proposal", key);
        if (!payload.equals(replay.get("request_hash")))
            throw failure(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "Khóa đã dùng cho dữ liệu khác");
        if (replay.get("response_body") != null) {
            try { return mapper.readValue(replay.get("response_body").toString(), ProposalView.class); }
            catch (JsonProcessingException ex) { throw new IllegalStateException(ex); }
        }
        checkCategory(request.primaryCategoryId());
        if (request.secondaryCategoryIds() != null) request.secondaryCategoryIds().forEach(this::checkCategory);
        for (String imageId : request.imageIds()) {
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
        }
        String id = UUID.randomUUID().toString();
        jdbc.update("insert into place_proposals(id,proposer_id,name,primary_category_id,address,latitude,longitude,status) values (?,?,?,?,?,?,?,'PENDING')",
                id, actor, request.name().trim(), request.primaryCategoryId(), request.address() == null ? null : request.address().trim(), request.latitude(), request.longitude());
        for (String imageId : request.imageIds()) jdbc.update("insert into proposal_images(proposal_id,media_id) values (?,?)", id, imageId);
        if (request.secondaryCategoryIds() != null) for (String category : request.secondaryCategoryIds())
            jdbc.update("insert into place_proposal_secondary_categories(proposal_id,category_id) values (?,?)", id, category);
        ProposalView result = get(id);
        jdbc.update("update post_idempotency set response_status=201,response_body=cast(? as jsonb) where actor_id=? and operation=? and request_key=?",
                json(result), actor, "create-proposal", key);
        return result;
    }

    @Transactional(readOnly = true)
    public ProposalView get(String id) {
        String actor = actor();
        var rows = jdbc.query("select * from place_proposals where id=?", (rs, n) -> {
            if (!admin() && !actor.equals(rs.getString("proposer_id"))) throw missing();
            return view(rs);
        }, id);
        if (rows.isEmpty()) throw missing();
        return rows.get(0);
    }

    @Transactional(readOnly = true)
    public List<ProposalView> pending(int page, int size) {
        actor();
        if (!admin()) throw failure(HttpStatus.FORBIDDEN, "FORBIDDEN", "Chỉ Admin được xem hàng chờ");
        if (page < 0 || size < 1 || size > 100) throw failure(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Phân trang không hợp lệ");
        return jdbc.query("select * from place_proposals where status='PENDING' order by created_at,id limit ? offset ?",
                (rs, n) -> view(rs), size, (long)page * size);
    }

    private ProposalView view(ResultSet rs) throws SQLException {
        String id = rs.getString("id");
        return new ProposalView(id, rs.getString("status"), rs.getString("name"), rs.getString("primary_category_id"),
                jdbc.queryForList("select category_id from place_proposal_secondary_categories where proposal_id=? order by category_id", String.class, id),
                jdbc.queryForList("select media_id from proposal_images where proposal_id=? order by media_id", String.class, id),
                rs.getString("address"), (Double)rs.getObject("latitude"), (Double)rs.getObject("longitude"),
                rs.getTimestamp("created_at").toInstant(), rs.getString("place_id"), rs.getString("rejection_reason"));
    }
    private void validate(ProposalRequest r) {
        if (r == null || blank(r.name()) || r.name().trim().length() > 255 || blank(r.primaryCategoryId()) || r.imageIds() == null || r.imageIds().isEmpty() || r.imageIds().size() > 20 || !uniqueIds(r.imageIds())
                || r.secondaryCategoryIds() != null && !uniqueIds(r.secondaryCategoryIds()))
            throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_PROPOSAL", "Cần tên, lĩnh vực và 1–20 ảnh hợp lệ không trùng");
        boolean lat = r.latitude() != null, lon = r.longitude() != null;
        if (lat != lon || lat && (!Double.isFinite(r.latitude()) || !Double.isFinite(r.longitude()) || Math.abs(r.latitude()) > 90 || Math.abs(r.longitude()) > 180)
                || blank(r.address()) && !lat || r.address() != null && r.address().isBlank())
            throw failure(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_LOCATION", "Cần địa chỉ hoặc cặp tọa độ hợp lệ");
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
    private boolean admin() { return CurrentUserContext.getRoles() != null && CurrentUserContext.getRoles().contains("ADMIN"); }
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
