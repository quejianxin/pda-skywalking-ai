package com.pda.monitor.ingest.model;

/**
 * 组合游标：发生时间（或下载时间）与记录键。
 */
public record PageCursor(long anchor, String id) {
}
