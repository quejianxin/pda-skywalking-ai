package com.pda.monitor.ingest.repository;

import com.pda.monitor.ingest.model.ObjectRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 证据包对象元数据。
 */
@Repository
public class ObjectRepository {

    private final JdbcTemplate jdbc;

    public ObjectRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<ObjectRecord> find(String objectKey) {
        List<ObjectRecord> rows = jdbc.query(
                "SELECT object_key, checksum, size_bytes, uploaded_at, deleted_at, delete_reason "
                        + "FROM ingest_object WHERE object_key = ?",
                ObjectRepository::mapRow, objectKey);
        return rows.stream().findFirst();
    }

    public void save(ObjectRecord record) {
        int updated = jdbc.update(
                "UPDATE ingest_object SET checksum = ?, size_bytes = ?, uploaded_at = ?, deleted_at = ?, "
                        + "delete_reason = ? WHERE object_key = ?",
                record.checksum(), record.sizeBytes(), record.uploadedAt(), record.deletedAt(),
                record.deleteReason(), record.objectKey());
        if (updated == 0) {
            jdbc.update("INSERT INTO ingest_object "
                            + "(object_key, checksum, size_bytes, uploaded_at, deleted_at, delete_reason) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    record.objectKey(), record.checksum(), record.sizeBytes(), record.uploadedAt(),
                    record.deletedAt(), record.deleteReason());
        }
    }

    public void markDeleted(String objectKey, long deletedAt, String reason) {
        jdbc.update("UPDATE ingest_object SET deleted_at = ?, delete_reason = ? WHERE object_key = ?",
                deletedAt, reason, objectKey);
    }

    /**
     * 找出未被任何未过期批次引用且上传时间超过留存期的对象。
     */
    public List<ObjectRecord> findOrphans(long uploadedBefore, int limit) {
        return List.copyOf(jdbc.query(
                "SELECT o.object_key, o.checksum, o.size_bytes, o.uploaded_at, o.deleted_at, o.delete_reason "
                        + "FROM ingest_object o WHERE o.deleted_at IS NULL AND o.uploaded_at <= ? "
                        + "AND NOT EXISTS (SELECT 1 FROM ingest_event e "
                        + "JOIN ingest_batch b ON b.batch_id = e.batch_id "
                        + "WHERE e.payload_ref = o.object_key AND b.status <> 'EXPIRED') "
                        + "ORDER BY o.uploaded_at LIMIT ?",
                ObjectRepository::mapRow, uploadedBefore, limit));
    }

    private static ObjectRecord mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        String objectKey = rs.getString("object_key");
        String checksum = rs.getString("checksum");
        long sizeBytes = rs.getLong("size_bytes");
        long uploadedAt = rs.getLong("uploaded_at");
        long deletedAt = rs.getLong("deleted_at");
        boolean deletedNull = rs.wasNull();
        return new ObjectRecord(objectKey, checksum, sizeBytes, uploadedAt,
                deletedNull ? null : deletedAt, rs.getString("delete_reason"));
    }
}
