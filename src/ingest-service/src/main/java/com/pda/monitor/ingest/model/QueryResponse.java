package com.pda.monitor.ingest.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 查询响应（MOD-INGEST-LIST）。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record QueryResponse<T>(List<T> items, String nextCursor, long total) {

    public QueryResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
