package com.pda.monitor.diag.web;

import com.pda.monitor.diag.evidence.IngestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 数据接入只读接口（M3 管理台）：代理 ingest 统计与事件列表，隐藏 ops 令牌。
 */
@RestController
public class IngestController {

    private static final int MAX_EVENTS = 200;

    private final IngestClient ingestClient;

    public IngestController(IngestClient ingestClient) {
        this.ingestClient = ingestClient;
    }

    @GetMapping("/diagnosis/ingest/stats")
    public Map<String, Object> stats() {
        return ingestClient.stats();
    }

    @GetMapping("/diagnosis/ingest/events")
    public List<Map<String, Object>> events(@RequestParam(defaultValue = "50") int limit) {
        return ingestClient.recentEvents(Math.max(1, Math.min(limit, MAX_EVENTS)));
    }
}
