package com.pda.monitor.ingest.repository;

import com.pda.monitor.ingest.model.StoredEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 证据事件持久化。
 */
@Repository
public class EventRepository {

    private static final String COLUMNS =
            "event_id, batch_id, instance_id, node_id, trace_id, span_id, event_type, occurred_at, "
                    + "node_status, sql_template, payload_ref, checksum, received_at, event_seq";

    private final JdbcTemplate jdbc;

    public EventRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean existsById(String eventId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM ingest_event WHERE event_id = ?",
                Integer.class, eventId);
        return count != null && count > 0;
    }

    public void insert(StoredEvent event) {
        jdbc.update("INSERT INTO ingest_event (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                event.eventId(), event.batchId(), event.instanceId(), event.nodeId(), event.traceId(),
                event.spanId(), event.eventType(), event.occurredAt(), event.status(), event.sqlTemplate(),
                event.payloadRef(), event.checksum(), event.receivedAt(), event.eventSeq());
    }

    public List<StoredEvent> findByBatchIds(Collection<String> batchIds) {
        if (batchIds == null || batchIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", Collections.nCopies(batchIds.size(), "?"));
        String sql = "SELECT " + COLUMNS + " FROM ingest_event WHERE batch_id IN (" + placeholders
                + ") ORDER BY batch_id, event_seq";
        return List.copyOf(jdbc.query(sql, EventRepository::mapRow, batchIds.toArray()));
    }

    public List<String> findObjectKeysByBatch(String batchId) {
        return List.copyOf(jdbc.queryForList(
                "SELECT DISTINCT payload_ref FROM ingest_event WHERE batch_id = ? AND payload_ref IS NOT NULL",
                String.class, batchId));
    }

    public boolean isObjectReferencedByActiveBatch(String objectKey) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ingest_event e JOIN ingest_batch b ON b.batch_id = e.batch_id "
                        + "WHERE e.payload_ref = ? AND b.status <> 'EXPIRED'",
                Integer.class, objectKey);
        return count != null && count > 0;
    }

    public void deleteByBatch(String batchId) {
        jdbc.update("DELETE FROM ingest_event WHERE batch_id = ?", batchId);
    }

    static StoredEvent mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new StoredEvent(
                rs.getString("event_id"),
                rs.getString("batch_id"),
                rs.getString("instance_id"),
                rs.getString("node_id"),
                rs.getString("trace_id"),
                rs.getString("span_id"),
                rs.getString("event_type"),
                rs.getLong("occurred_at"),
                rs.getString("node_status"),
                rs.getString("sql_template"),
                rs.getString("payload_ref"),
                rs.getString("checksum"),
                rs.getLong("received_at"),
                rs.getInt("event_seq"));
    }
}
