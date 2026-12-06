package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/**
 * Truy cập các bảng assistant bằng JDBC.
 * Query nhận tham số riêng để tránh ghép SQL từ dữ liệu người dùng.
 */
@Repository
public class AssistantStore {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    public AssistantStore(JdbcTemplate jdbc) { this.jdbc=jdbc; this.named=new NamedParameterJdbcTemplate(jdbc); }
    public JdbcTemplate jdbc() {return jdbc;}
    public NamedParameterJdbcTemplate named() {return named;}
    public int update(String sql, Object... args) { return jdbc.update(sql,args); }
    public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) { return jdbc.query(sql,mapper,args); }
    public long count(String sql, Object... args) { return Objects.requireNonNull(jdbc.queryForObject(sql,Long.class,args)); }
    public Session session(String id, long owner, boolean lock) {
        return query("select * from assistant_sessions where id=? and owner_id=?" + (lock ? " for update" : ""),
            SESSION, id, owner).stream().findFirst().orElseThrow(AssistantFailure::missing);
    }
    public Index index(String id) {
        return query("select * from assistant_indexes where id=?", INDEX,id).stream().findFirst().orElseThrow(AssistantFailure::missing);
    }
    public Message message(String id) {
        return query("select * from assistant_messages where id=?", MESSAGE,id).stream().findFirst().orElseThrow(AssistantFailure::missing);
    }
    public static final RowMapper<Session> SESSION=(r,n)->{
        Long docId = number(r,"document_id");
        return new Session(r.getString("id"),r.getLong("owner_id"),
            docId == null ? 0L : docId,r.getString("title"),r.getLong("next_sequence"),
            r.getString("busy_message_id"),time(r,"busy_until"),r.getString("scope_type"),
            optionalBoolean(r,"is_pinned",false), optionalTime(r,"updated_at"));
    };
    public static final RowMapper<Index> INDEX=(r,n)->new Index(r.getString("id"),r.getLong("document_id"),
        number(r,"version_id"),r.getString("fingerprint"),r.getString("file_path"),r.getString("file_name"),
        r.getInt("version_number"),r.getString("status"),r.getInt("attempts"),r.getString("claim_token"),
        r.getString("error_code"),r.getInt("chunk_count"),r.getBoolean("partial_content"),
        r.getString("embedding_status"),r.getString("embedding_model"),r.getString("embedding_error_code"),
        r.getString("algorithm"),r.getString("scope_type"));
    public static final RowMapper<Message> MESSAGE=(r,n)->new Message(r.getString("id"),r.getString("session_id"),
        r.getString("client_message_id"),r.getString("role"),r.getLong("sequence_number"),r.getString("status"),
        r.getString("content"),r.getString("index_id"),r.getString("code"),r.getString("feedback"));
    public static final RowMapper<Chunk> CHUNK=(r,n)->new Chunk(r.getString("id"),r.getString("index_id"),
        r.getInt("ordinal"),r.getObject("page_number")==null ? null:r.getInt("page_number"),
        r.getString("section_label"),r.getString("content"),number(r,"start_offset"),number(r,"end_offset"),
        integer(r,"paragraph_number"),integer(r,"table_index"),integer(r,"start_line"),integer(r,"end_line"),
        r.getString("location_type"),r.getString("text_hash"),
        optionalDouble(r,"page_width"),optionalDouble(r,"page_height"),optionalString(r,"highlight_boxes"));
    static Long number(ResultSet r,String field) throws SQLException { Object v=r.getObject(field); return v==null?null:((Number)v).longValue(); }
    static Integer integer(ResultSet r,String field) throws SQLException { Object v=r.getObject(field); return v==null?null:((Number)v).intValue(); }
    static Double optionalDouble(ResultSet r,String field) {
        try { Object v=r.getObject(field); return v==null?null:((Number)v).doubleValue(); }
        catch(SQLException e) { return null; }
    }
    static String optionalString(ResultSet r,String field) {
        try { return r.getString(field); }
        catch(SQLException e) { return null; }
    }
    static boolean optionalBoolean(ResultSet r,String field,boolean fallback) {
        try { Object v=r.getObject(field); return v==null?fallback:r.getBoolean(field); }
        catch(SQLException e) { return fallback; }
    }
    static LocalDateTime optionalTime(ResultSet r,String field) {
        try { return time(r,field); }
        catch(SQLException e) { return null; }
    }
    static LocalDateTime time(ResultSet r,String field) throws SQLException { Timestamp t=r.getTimestamp(field); return t==null?null:t.toLocalDateTime(); }
}
