package com.pda.monitor.ingest.web;

import com.pda.monitor.ingest.error.ApiException;
import com.pda.monitor.ingest.error.ErrorCode;
import com.pda.monitor.ingest.model.EventQueryFilter;
import com.pda.monitor.ingest.model.QueryResponse;
import com.pda.monitor.ingest.model.StatsResponse;
import com.pda.monitor.ingest.service.QueryService;
import com.pda.monitor.ingest.service.StatsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 证据查询（CTR-INGEST-02 / OP-INGEST-02）与接入计数（CTR-INGEST-04 / OP-INGEST-05）。
 */
@RestController
public class EvidenceController {

    private static final int DEFAULT_LIMIT = 100;
    private static final int MAX_LIMIT = 500;

    private final QueryService queryService;
    private final StatsService statsService;

    public EvidenceController(QueryService queryService, StatsService statsService) {
        this.queryService = queryService;
        this.statsService = statsService;
    }

    @GetMapping("/evidence")
    public QueryResponse<?> query(@RequestParam Map<String, String> params) {
        String view = params.getOrDefault("view", "EVENT");
        int limit = parseLimit(params.get("limit"));
        String cursor = blankToNull(params.get("cursor"));
        if ("EVENT".equals(view)) {
            EventQueryFilter filter = new EventQueryFilter(
                    blankToNull(params.get("instanceId")),
                    blankToNull(params.get("traceId")),
                    blankToNull(params.get("nodeId")),
                    blankToNull(params.get("batchStatus")),
                    parseLong(params, "from"),
                    parseLong(params, "to"));
            return queryService.queryEvents(filter, cursor, limit);
        }
        if ("DOWNLOAD_AUDIT".equals(view)) {
            return queryService.queryDownloadAudits(
                    blankToNull(params.get("objectKey")),
                    parseLong(params, "from"),
                    parseLong(params, "to"),
                    cursor,
                    limit);
        }
        throw new ApiException(ErrorCode.BAD_QUERY, "view 枚举非法");
    }

    @GetMapping("/evidence/stats")
    public StatsResponse stats(@RequestParam Map<String, String> params) {
        return statsService.stats(parseLong(params, "from"), parseLong(params, "to"), blankToNull(params.get("batchStatus")));
    }

    private int parseLimit(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_LIMIT;
        }
        int limit;
        try {
            limit = Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            throw new ApiException(ErrorCode.BAD_QUERY, "limit 必须为整数");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new ApiException(ErrorCode.BAD_QUERY, "limit 取值范围为 1 至 500");
        }
        return limit;
    }

    private Long parseLong(Map<String, String> params, String name) {
        String value = params.get(name);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw new ApiException(ErrorCode.BAD_QUERY, name + " 必须为毫秒时间戳");
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
