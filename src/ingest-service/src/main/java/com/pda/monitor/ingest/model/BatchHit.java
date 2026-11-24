package com.pda.monitor.ingest.model;

/**
 * 查询命中的批次与其排序锚点（最近事件发生时间，无事件时取接收时间）。
 */
public record BatchHit(BatchRecord batch, long anchor) {
}
