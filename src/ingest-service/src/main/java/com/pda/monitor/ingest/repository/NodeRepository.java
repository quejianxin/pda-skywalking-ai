package com.pda.monitor.ingest.repository;

import com.pda.monitor.ingest.model.NodeLatest;
import com.pda.monitor.ingest.model.StoredEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 节点最新状态与历史行。按 occurredAt 收敛，迟到事件只追加历史。
 */
@Repository
public class NodeRepository {

    private final JdbcTemplate jdbc;

    public NodeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<NodeLatest> findLatest(String nodeId) {
        List<NodeLatest> rows = jdbc.query(
                "SELECT node_id, instance_id, node_status, occurred_at, updated_at "
                        + "FROM ingest_node_latest WHERE node_id = ?",
                (rs, rowNum) -> new NodeLatest(
                        rs.getString("node_id"),
                        rs.getString("instance_id"),
                        rs.getString("node_status"),
                        rs.getLong("occurred_at"),
                        rs.getLong("updated_at")),
                nodeId);
        return rows.stream().findFirst();
    }

    /**
     * 应用事件到节点状态与历史。
     */
    public void apply(StoredEvent event) {
        Optional<NodeLatest> latest = findLatest(event.nodeId());
        if (latest.isEmpty()) {
            insertLatest(event);
        } else if (event.occurredAt() >= latest.get().occurredAt()) {
            jdbc.update("UPDATE ingest_node_latest SET instance_id = ?, node_status = ?, occurred_at = ?, "
                            + "updated_at = ? WHERE node_id = ?",
                    event.instanceId(), event.status(), event.occurredAt(), event.receivedAt(), event.nodeId());
        }
        appendHistory(event);
    }

    private void insertLatest(StoredEvent event) {
        jdbc.update("INSERT INTO ingest_node_latest (node_id, instance_id, node_status, occurred_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?)",
                event.nodeId(), event.instanceId(), event.status(), event.occurredAt(), event.receivedAt());
    }

    private void appendHistory(StoredEvent event) {
        jdbc.update("INSERT INTO ingest_node_history "
                        + "(node_id, instance_id, event_id, node_status, occurred_at, received_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?)",
                event.nodeId(), event.instanceId(), event.eventId(), event.status(),
                event.occurredAt(), event.receivedAt());
    }
}
