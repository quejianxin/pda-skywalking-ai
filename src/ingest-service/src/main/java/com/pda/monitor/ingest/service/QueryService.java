package com.pda.monitor.ingest.service;

import com.pda.monitor.ingest.config.IngestProperties;
import com.pda.monitor.ingest.error.ApiException;
import com.pda.monitor.ingest.error.ErrorCode;
import com.pda.monitor.ingest.model.AuditRecord;
import com.pda.monitor.ingest.model.BatchHit;
import com.pda.monitor.ingest.model.BatchRecord;
import com.pda.monitor.ingest.model.DownloadAuditView;
import com.pda.monitor.ingest.model.EventQueryFilter;
import com.pda.monitor.ingest.model.EvidenceBatchView;
import com.pda.monitor.ingest.model.EvidenceEventView;
import com.pda.monitor.ingest.model.PageCursor;
import com.pda.monitor.ingest.model.QueryResponse;
import com.pda.monitor.ingest.model.StoredEvent;
import com.pda.monitor.ingest.repository.AuditRepository;
import com.pda.monitor.ingest.repository.EventRepository;
import com.pda.monitor.ingest.repository.EvidenceQueryRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 证据查询：EVENT 视图与 DOWNLOAD_AUDIT 视图。
 */
@Service
public class QueryService {

    private final EvidenceQueryRepository queryRepository;
    private final EventRepository eventRepository;
    private final AuditRepository auditRepository;
    private final IngestProperties properties;

    public QueryService(EvidenceQueryRepository queryRepository, EventRepository eventRepository,
                        AuditRepository auditRepository, IngestProperties properties) {
        this.queryRepository = queryRepository;
        this.eventRepository = eventRepository;
        this.auditRepository = auditRepository;
        this.properties = properties;
    }

    public QueryResponse<EvidenceBatchView> queryEvents(EventQueryFilter filter, String cursorValue, int limit) {
        QueryRules.validateStatus(filter.batchStatus());
        QueryRules.validateRange(filter.from(), filter.to());
        long start = System.currentTimeMillis();
        PageCursor cursor = cursorValue == null ? null : CursorCodec.decode(cursorValue);
        long total = queryRepository.count(filter);
        List<BatchHit> hits = queryRepository.search(filter, cursor, limit + 1);
        boolean hasMore = hits.size() > limit;
        List<BatchHit> page = hasMore ? hits.subList(0, limit) : hits;
        List<EvidenceBatchView> items = buildBatchViews(page);
        String nextCursor = nextCursor(page, hasMore);
        ensureNotTimeout(start);
        return new QueryResponse<>(items, nextCursor, total);
    }

    public QueryResponse<DownloadAuditView> queryDownloadAudits(String objectKey, Long from, Long to,
                                                                String cursorValue, int limit) {
        QueryRules.validateRange(from, to);
        long start = System.currentTimeMillis();
        PageCursor cursor = cursorValue == null ? null : CursorCodec.decode(cursorValue);
        long total = auditRepository.count(objectKey, from, to);
        List<AuditRecord> rows = auditRepository.search(objectKey, from, to, cursor, limit + 1);
        boolean hasMore = rows.size() > limit;
        List<AuditRecord> page = hasMore ? rows.subList(0, limit) : rows;
        List<DownloadAuditView> items = page.stream()
                .map(row -> new DownloadAuditView(row.auditId(), row.objectKey(), row.downloadTime(), row.downloaderId()))
                .toList();
        String nextCursor = null;
        if (hasMore && !page.isEmpty()) {
            AuditRecord last = page.get(page.size() - 1);
            nextCursor = CursorCodec.encode(last.downloadTime(), last.auditId());
        }
        ensureNotTimeout(start);
        return new QueryResponse<>(List.copyOf(items), nextCursor, total);
    }

    private List<EvidenceBatchView> buildBatchViews(List<BatchHit> page) {
        List<String> batchIds = page.stream().map(hit -> hit.batch().batchId()).toList();
        Map<String, List<StoredEvent>> eventsByBatch = eventRepository.findByBatchIds(batchIds).stream()
                .collect(Collectors.groupingBy(StoredEvent::batchId));
        List<EvidenceBatchView> items = new ArrayList<>();
        for (BatchHit hit : page) {
            BatchRecord batch = hit.batch();
            List<EvidenceEventView> events = eventsByBatch.getOrDefault(batch.batchId(), List.of()).stream()
                    .map(QueryService::toEventView)
                    .toList();
            items.add(new EvidenceBatchView(batch.batchId(), batch.status(), batch.instanceId(), batch.receivedAt(),
                    batch.exportId(), gapText(batch), events));
        }
        return List.copyOf(items);
    }

    private String nextCursor(List<BatchHit> page, boolean hasMore) {
        if (!hasMore || page.isEmpty()) {
            return null;
        }
        BatchHit last = page.get(page.size() - 1);
        return CursorCodec.encode(last.anchor(), last.batch().batchId());
    }

    private static EvidenceEventView toEventView(StoredEvent event) {
        return new EvidenceEventView(event.eventId(), event.nodeId(), event.traceId(), event.spanId(),
                event.eventType(), event.occurredAt(), event.status(), event.sqlTemplate(),
                event.payloadRef(), event.checksum());
    }

    private static String gapText(BatchRecord batch) {
        if (batch.lostCount() <= 0) {
            return null;
        }
        String coverage = batch.coverageRange() == null ? "" : "，覆盖区间 " + batch.coverageRange();
        return "丢失计数 " + batch.lostCount() + coverage;
    }

    private void ensureNotTimeout(long start) {
        if (System.currentTimeMillis() - start > properties.queryTimeoutMs()) {
            throw new ApiException(ErrorCode.QUERY_TIMEOUT, ErrorCode.QUERY_TIMEOUT.defaultMessage());
        }
    }
}
