package com.pda.monitor.ingest.repository;

import com.pda.monitor.ingest.model.AuditRecord;
import com.pda.monitor.ingest.model.PageCursor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

/**
 * 下载审计持久化与查询。
 */
@Repository
public class AuditRepository {

    private final JdbcTemplate jdbc;

    public AuditRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(AuditRecord record) {
        jdbc.update("INSERT INTO ingest_download_audit "
                        + "(audit_id, object_key, download_time, downloader_id) VALUES (?, ?, ?, ?)",
                record.auditId(), record.objectKey(), record.downloadTime(), record.downloaderId());
    }

    public List<AuditRecord> search(String objectKey, Long from, Long to, PageCursor cursor, int limit) {
        StringBuilder sql = new StringBuilder(
                "SELECT audit_id, object_key, download_time, downloader_id FROM ingest_download_audit WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        appendFilters(sql, args, objectKey, from, to);
        if (cursor != null) {
            sql.append(" AND (download_time < ? OR (download_time = ? AND audit_id < ?))");
            args.add(cursor.anchor());
            args.add(cursor.anchor());
            args.add(cursor.id());
        }
        sql.append(" ORDER BY download_time DESC, audit_id DESC LIMIT ?");
        args.add(limit);
        return List.copyOf(jdbc.query(sql.toString(), AuditRepository::mapRow, args.toArray()));
    }

    public long count(String objectKey, Long from, Long to) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM ingest_download_audit WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        appendFilters(sql, args, objectKey, from, to);
        Long value = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return value == null ? 0 : value;
    }

    private void appendFilters(StringBuilder sql, List<Object> args, String objectKey, Long from, Long to) {
        if (objectKey != null && !objectKey.isBlank()) {
            sql.append(" AND object_key = ?");
            args.add(objectKey);
        }
        if (from != null) {
            sql.append(" AND download_time >= ?");
            args.add(from);
        }
        if (to != null) {
            sql.append(" AND download_time <= ?");
            args.add(to);
        }
    }

    private static AuditRecord mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new AuditRecord(
                rs.getString("audit_id"),
                rs.getString("object_key"),
                rs.getLong("download_time"),
                rs.getString("downloader_id"));
    }
}
