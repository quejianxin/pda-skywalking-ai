package com.pda.monitor.ingest.repository;

import com.pda.monitor.ingest.model.BatchHit;
import com.pda.monitor.ingest.model.EventQueryFilter;
import com.pda.monitor.ingest.model.PageCursor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

/**
 * EVENT 视图查询：按事件过滤条件命中批次，按最近事件发生时间倒序分页。
 */
@Repository
public class EvidenceQueryRepository {

    private static final String ANCHOR =
            "COALESCE((SELECT MAX(e.occurred_at) FROM ingest_event e WHERE e.batch_id = b.batch_id), b.received_at)";

    private final JdbcTemplate jdbc;

    public EvidenceQueryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<BatchHit> search(EventQueryFilter filter, PageCursor cursor, int limit) {
        StringBuilder sql = new StringBuilder("SELECT b.*, ").append(ANCHOR).append(" AS anchor ")
                .append("FROM ingest_batch b WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        appendFilters(sql, args, filter);
        if (cursor != null) {
            sql.append(" AND (").append(ANCHOR).append(" < ? OR (").append(ANCHOR)
                    .append(" = ? AND b.batch_id < ?))");
            args.add(cursor.anchor());
            args.add(cursor.anchor());
            args.add(cursor.id());
        }
        sql.append(" ORDER BY anchor DESC, b.batch_id DESC LIMIT ?");
        args.add(limit);
        return List.copyOf(jdbc.query(sql.toString(), EvidenceQueryRepository::mapHit, args.toArray()));
    }

    public long count(EventQueryFilter filter) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM ingest_batch b WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        appendFilters(sql, args, filter);
        Long value = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return value == null ? 0 : value;
    }

    private void appendFilters(StringBuilder sql, List<Object> args, EventQueryFilter filter) {
        if (filter.instanceId() != null && !filter.instanceId().isBlank()) {
            sql.append(" AND b.instance_id = ?");
            args.add(filter.instanceId());
        }
        if (filter.batchStatus() != null && !filter.batchStatus().isBlank()) {
            sql.append(" AND b.status = ?");
            args.add(filter.batchStatus());
        }
        if (filter.from() != null) {
            sql.append(" AND ").append(ANCHOR).append(" >= ?");
            args.add(filter.from());
        }
        if (filter.to() != null) {
            sql.append(" AND ").append(ANCHOR).append(" <= ?");
            args.add(filter.to());
        }
        if (filter.traceId() != null && !filter.traceId().isBlank()) {
            sql.append(" AND EXISTS (SELECT 1 FROM ingest_event ex WHERE ex.batch_id = b.batch_id AND ex.trace_id = ?)");
            args.add(filter.traceId());
        }
        if (filter.nodeId() != null && !filter.nodeId().isBlank()) {
            sql.append(" AND EXISTS (SELECT 1 FROM ingest_event ex WHERE ex.batch_id = b.batch_id AND ex.node_id = ?)");
            args.add(filter.nodeId());
        }
    }

    private static BatchHit mapHit(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new BatchHit(BatchRepository.mapRow(rs, rowNum), rs.getLong("anchor"));
    }
}
