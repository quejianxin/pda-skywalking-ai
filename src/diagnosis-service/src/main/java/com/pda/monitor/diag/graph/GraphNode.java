package com.pda.monitor.diag.graph;

import com.pda.monitor.diag.model.SpanView;

import java.util.List;

/**
 * 瀑布/执行图节点。
 *
 * @param children          子节点（按开始时间排序）
 * @param confidence        direct=显式父子；inferred=时间包含推断挂载
 */
public record GraphNode(
        SpanView span,
        NodeKind kind,
        String segment,
        long startMs,
        long endMs,
        long selfTimeMs,
        boolean criticalPath,
        String confidence,
        List<GraphNode> children) {
}
