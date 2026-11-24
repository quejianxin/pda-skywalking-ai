package com.pda.monitor.ingest.repository;

import com.pda.monitor.ingest.model.BatchRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/**
 * 证据批次持久化与状态迁移。
 */
@Repository
public class BatchRepository {

    private static final String COLUMNS =
            "batch_id, instance_id, export_id, lost_count, coverage_range, status, accepted_count, "
                    + "skipped_count, failed_count, rejected_events, reject_reason, received_at, finished_at, retain_until";

    private final JdbcTemplate jdbc;
    private final CounterRepository counterRepository;

    public BatchRepository(JdbcTemplate jdbc, CounterRepository counterRepository) {
        this.jdbc = jdbc;
        this.counterRepository = counterRepository;
    }

    public Optional<BatchRecord> find(String batchId) {
        List<BatchRecord> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM ingest_batch WHERE batch_id = ?",
                BatchRepository::mapRow, batchId);
        return rows.stream().findFirst();
    }

    /**
     * 首收或结束后重收：写入 RECEIVED 并累计接收批次计数。
     */
    @Transactional
    public void claimReceived(BatchRecord record) {
        insert(record);
        counterRepository.insertLedger("received_batch", null, record.receivedAt(), 1, record.batchId());
    }

    /**
     * REJECTED 重发：删除原记录后写入同 batchId 的新记录，记录数不增加。
     */
    @Transactional
    public void replaceRejectedWithReceived(BatchRecord record) {
        jdbc.update("DELETE FROM ingest_batch WHERE batch_id = ? AND status = 'REJECTED'", record.batchId());
        insert(record);
        counterRepository.insertLedger("received_batch", null, record.receivedAt(), 1, record.batchId());
    }

    public int updateFinal(String batchId, String status, int accepted, int skipped, int failed,
                           String rejectedEventsJson, long finishedAt) {
        return jdbc.update(
                "UPDATE ingest_batch SET status = ?, accepted_count = ?, skipped_count = ?, failed_count = ?, "
                        + "rejected_events = ?, finished_at = ? WHERE batch_id = ? AND status = 'RECEIVED'",
                status, accepted, skipped, failed, rejectedEventsJson, finishedAt, batchId);
    }

    public int markRejectedFromReceived(String batchId, String reason, int failed, String rejectedEventsJson,
                                        long finishedAt) {
        return jdbc.update(
                "UPDATE ingest_batch SET status = 'REJECTED', failed_count = ?, rejected_events = ?, "
                        + "reject_reason = ?, finished_at = ? WHERE batch_id = ? AND status = 'RECEIVED'",
                failed, rejectedEventsJson, reason, finishedAt, batchId);
    }

    public int markExpired(String batchId) {
        return jdbc.update("UPDATE ingest_batch SET status = 'EXPIRED' "
                + "WHERE batch_id = ? AND status IN ('PERSISTED', 'PARTIAL', 'REJECTED')", batchId);
    }

    public List<BatchRecord> findExpireCandidates(long now, int limit) {
        return List.copyOf(jdbc.query(
                "SELECT " + COLUMNS + " FROM ingest_batch WHERE retain_until <= ? "
                        + "AND status IN ('PERSISTED', 'PARTIAL', 'REJECTED') ORDER BY retain_until LIMIT ?",
                BatchRepository::mapRow, now, limit));
    }

    public List<BatchRecord> findStuckReceived(long receivedBefore, int limit) {
        return List.copyOf(jdbc.query(
                "SELECT " + COLUMNS + " FROM ingest_batch WHERE status = 'RECEIVED' AND received_at < ? "
                        + "ORDER BY received_at LIMIT ?",
                BatchRepository::mapRow, receivedBefore, limit));
    }

    private void insert(BatchRecord record) {
        jdbc.update("INSERT INTO ingest_batch (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                record.batchId(), record.instanceId(), record.exportId(), record.lostCount(),
                record.coverageRange(), record.status(), record.acceptedCount(), record.skippedCount(),
                record.failedCount(), record.rejectedEventsJson(), record.rejectReason(), record.receivedAt(),
                record.finishedAt(), record.retainUntil());
    }

    static BatchRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        long finishedAt = rs.getLong("finished_at");
        boolean finishedNull = rs.wasNull();
        return new BatchRecord(
                rs.getString("batch_id"),
                rs.getString("instance_id"),
                rs.getString("export_id"),
                rs.getLong("lost_count"),
                rs.getString("coverage_range"),
                rs.getString("status"),
                rs.getLong("accepted_count"),
                rs.getLong("skipped_count"),
                rs.getLong("failed_count"),
                rs.getString("rejected_events"),
                rs.getString("reject_reason"),
                rs.getLong("received_at"),
                finishedNull ? null : finishedAt,
                rs.getLong("retain_until"));
    }
}
