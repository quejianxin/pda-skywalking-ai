package com.pda.monitor.ingest.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

/**
 * 接入计数流水。计数只追加不回退，按处理时间窗与结果状态聚合。
 */
@Repository
public class CounterRepository {

    private final JdbcTemplate jdbc;

    public CounterRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insertLedger(String metric, String resultStatus, long recordedAt, long delta, String batchId) {
        jdbc.update("INSERT INTO ingest_counter_ledger "
                        + "(metric, result_status, recorded_at, delta_value, batch_id) VALUES (?, ?, ?, ?, ?)",
                metric, resultStatus, recordedAt, delta, batchId);
    }

    /**
     * 批次落终态后回填本次接收流水的状态；只更新该批次最近一条接收流水。
     */
    public int updateReceivedLedgerStatus(String batchId, String status) {
        List<Long> ids = jdbc.queryForList(
                "SELECT MAX(ledger_id) FROM ingest_counter_ledger WHERE metric = 'received_batch' AND batch_id = ?",
                Long.class, batchId);
        if (ids.isEmpty() || ids.get(0) == null) {
            return 0;
        }
        return jdbc.update("UPDATE ingest_counter_ledger SET result_status = ? WHERE ledger_id = ?",
                status, ids.get(0));
    }

    public long sum(String metric, Long from, Long to, String resultStatus) {
        StringBuilder sql = new StringBuilder(
                "SELECT COALESCE(SUM(delta_value), 0) FROM ingest_counter_ledger WHERE metric = ?");
        List<Object> args = new ArrayList<>();
        args.add(metric);
        if (from != null) {
            sql.append(" AND recorded_at >= ?");
            args.add(from);
        }
        if (to != null) {
            sql.append(" AND recorded_at <= ?");
            args.add(to);
        }
        if (resultStatus != null) {
            sql.append(" AND result_status = ?");
            args.add(resultStatus);
        }
        Long value = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return value == null ? 0 : value;
    }
}
