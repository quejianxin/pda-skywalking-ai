package com.pda.monitor.ingest.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pda.monitor.ingest.config.IngestProperties;
import com.pda.monitor.ingest.error.ApiException;
import com.pda.monitor.ingest.error.ErrorCode;
import com.pda.monitor.ingest.model.BatchRecord;
import com.pda.monitor.ingest.model.BatchRequest;
import com.pda.monitor.ingest.model.BatchResult;
import com.pda.monitor.ingest.model.EventRequest;
import com.pda.monitor.ingest.model.RejectedEvent;
import com.pda.monitor.ingest.model.StoredEvent;
import com.pda.monitor.ingest.repository.BatchRepository;
import com.pda.monitor.ingest.repository.EventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Semaphore;

/**
 * 批次接收编排：幂等短路、校验、去重、节点收敛与终态计数。
 */
@Service
public class BatchService {

    private static final Logger LOG = LoggerFactory.getLogger(BatchService.class);
    private static final String RECEIVED = "RECEIVED";
    private static final String PERSISTED = "PERSISTED";
    private static final String PARTIAL = "PARTIAL";
    private static final String REJECTED = "REJECTED";
    private static final String EXPIRED = "EXPIRED";
    private static final String TRACE_MISSING = "TRACE_MISSING";
    private static final long POLL_INTERVAL_MS = 50L;

    private final BatchRepository batchRepository;
    private final EventRepository eventRepository;
    private final BatchValidator batchValidator;
    private final EventValidator eventValidator;
    private final BatchPersistenceService persistenceService;
    private final IngestProperties properties;
    private final ObjectMapper objectMapper;
    private final Semaphore permits;

    public BatchService(BatchRepository batchRepository, EventRepository eventRepository,
                        BatchValidator batchValidator, EventValidator eventValidator,
                        BatchPersistenceService persistenceService, IngestProperties properties,
                        ObjectMapper objectMapper) {
        this.batchRepository = batchRepository;
        this.eventRepository = eventRepository;
        this.batchValidator = batchValidator;
        this.eventValidator = eventValidator;
        this.persistenceService = persistenceService;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.permits = new Semaphore(properties.maxConcurrentBatches());
    }

    public BatchResult ingest(BatchRequest request) {
        String batchId = request == null ? null : request.batchId();
        if (!batchValidator.isValidUuid(batchId)) {
            throw new ApiException(ErrorCode.BAD_BATCH, "batchId 缺失或格式非法");
        }
        BatchRecord existing = batchRepository.find(batchId).orElse(null);
        if (existing != null) {
            Optional<BatchResult> settled = settledResult(existing);
            if (settled.isPresent()) {
                return settled.get();
            }
        }
        if (!permits.tryAcquire()) {
            throw new ApiException(ErrorCode.OVERLOAD, ErrorCode.OVERLOAD.defaultMessage());
        }
        try {
            return claimAndProcess(request, batchId);
        } finally {
            permits.release();
        }
    }

    private Optional<BatchResult> settledResult(BatchRecord batch) {
        switch (batch.status()) {
            case PERSISTED, PARTIAL -> {
                return Optional.of(toResult(batch));
            }
            case EXPIRED -> throw new ApiException(ErrorCode.BAD_BATCH, "批次已过期，不再接收写入");
            case RECEIVED -> {
                return Optional.of(waitForSettled(batch.batchId()));
            }
            default -> {
                return Optional.empty();
            }
        }
    }

    private BatchResult waitForSettled(String batchId) {
        long deadline = System.currentTimeMillis() + properties.idempotentWaitMs();
        while (true) {
            BatchRecord current = batchRepository.find(batchId).orElse(null);
            if (current == null) {
                return receivedResult(batchId);
            }
            if (!RECEIVED.equals(current.status())) {
                return toResult(current);
            }
            if (System.currentTimeMillis() >= deadline) {
                return receivedResult(batchId);
            }
            if (!sleep()) {
                return receivedResult(batchId);
            }
        }
    }

    private BatchResult receivedResult(String batchId) {
        return new BatchResult(batchId, RECEIVED, 0, 0, List.of());
    }

    private boolean sleep() {
        try {
            Thread.sleep(POLL_INTERVAL_MS);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private BatchResult claimAndProcess(BatchRequest request, String batchId) {
        BatchRecord existing = batchRepository.find(batchId).orElse(null);
        if (existing != null) {
            Optional<BatchResult> settled = settledResult(existing);
            if (settled.isPresent()) {
                return settled.get();
            }
        }
        BatchRecord claim = buildClaim(request, batchId);
        try {
            if (existing != null && REJECTED.equals(existing.status())) {
                batchRepository.replaceRejectedWithReceived(claim);
            } else {
                batchRepository.claimReceived(claim);
            }
        } catch (DuplicateKeyException ex) {
            return waitForSettled(batchId);
        }
        String headerError = batchValidator.validateHeader(request);
        if (headerError != null) {
            throw reject(claim, headerError, List.of(), "批次校验失败：" + headerError);
        }
        return processEvents(claim, request);
    }

    private BatchRecord buildClaim(BatchRequest request, String batchId) {
        long now = System.currentTimeMillis();
        long lostCount = request.lostCount() == null || request.lostCount() < 0 ? 0 : request.lostCount();
        String instanceId = request.instanceId() == null ? "" : truncate(request.instanceId(), 64);
        return new BatchRecord(
                batchId,
                instanceId,
                truncate(blankToNull(request.exportId()), 36),
                lostCount,
                truncate(blankToNull(request.coverageRange()), 255),
                RECEIVED,
                0, 0, 0,
                "[]",
                null,
                now,
                null,
                now + properties.retentionMs());
    }

    private BatchResult processEvents(BatchRecord claim, BatchRequest request) {
        List<EventRequest> events = request.safeEvents();
        List<StoredEvent> candidates = new ArrayList<>();
        List<RejectedEvent> rejected = new ArrayList<>();
        long deadlineAt = claim.receivedAt() + properties.maxProcessingMs();
        int sequence = 0;
        for (EventRequest event : events) {
            ensureWithinDeadline(claim, deadlineAt);
            Optional<String> error = eventValidator.validate(event);
            if (error.isPresent()) {
                rejected.add(new RejectedEvent(event == null ? null : event.eventId(), error.get()));
                continue;
            }
            sequence++;
            candidates.add(toStoredEvent(event, claim, sequence));
        }
        if (rejected.size() == events.size()) {
            throw reject(claim, "全部事件校验失败", rejected, "批次内全部事件校验失败");
        }
        int skipped = 0;
        List<StoredEvent> accepted = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (StoredEvent candidate : candidates) {
            if (!seen.add(candidate.eventId()) || eventRepository.existsById(candidate.eventId())) {
                skipped++;
                continue;
            }
            accepted.add(candidate);
        }
        String status = rejected.isEmpty() ? PERSISTED : PARTIAL;
        ensureWithinDeadline(claim, deadlineAt);
        long now = System.currentTimeMillis();
        persistenceService.persistSuccess(claim, accepted, skipped, rejected, status, now);
        LOG.info("批次处理完成：batchId={}, status={}, accepted={}, skipped={}, failed={}",
                claim.batchId(), status, accepted.size(), skipped, rejected.size());
        return new BatchResult(claim.batchId(), status, accepted.size(), skipped, rejected);
    }

    /**
     * RULE-INGEST-09：单批处理超过时限时整批回滚并返回 503。
     * 事件只在事务末尾落库，因此此处抛出时不保留事件记录，批次保持 RECEIVED 由滞留补偿处置。
     */
    private void ensureWithinDeadline(BatchRecord claim, long deadlineAt) {
        if (System.currentTimeMillis() > deadlineAt) {
            LOG.warn("批次处理超过时限，批次保持 RECEIVED：batchId={}", claim.batchId());
            throw new ApiException(ErrorCode.STORAGE_UNAVAILABLE, "批次处理超过时限，请按退避参数重发");
        }
    }

    private StoredEvent toStoredEvent(EventRequest event, BatchRecord claim, int sequence) {
        String payloadRef = blankToNull(event.payloadRef());
        return new StoredEvent(
                event.eventId(),
                claim.batchId(),
                claim.instanceId(),
                event.nodeId(),
                blankTo(blankToNull(event.traceId()), TRACE_MISSING),
                blankTo(blankToNull(event.spanId()), TRACE_MISSING),
                event.eventType(),
                event.occurredAt(),
                event.status(),
                blankToNull(event.sqlTemplate()),
                payloadRef,
                payloadRef == null ? null : event.checksum(),
                System.currentTimeMillis(),
                sequence);
    }

    private ApiException reject(BatchRecord claim, String reason, List<RejectedEvent> rejected, String message) {
        long now = System.currentTimeMillis();
        persistenceService.persistRejected(claim, rejected, reason, now);
        LOG.warn("批次被拒收：batchId={}, reason={}", claim.batchId(), reason);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("batchId", claim.batchId());
        details.put("acceptedCount", 0);
        details.put("skippedCount", 0);
        details.put("rejectedEvents", List.copyOf(rejected));
        return new ApiException(ErrorCode.BAD_BATCH, message, details);
    }

    private BatchResult toResult(BatchRecord batch) {
        return new BatchResult(batch.batchId(), batch.status(), batch.acceptedCount(), batch.skippedCount(),
                parseRejected(batch.rejectedEventsJson()));
    }

    private List<RejectedEvent> parseRejected(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<RejectedEvent> parsed = objectMapper.readValue(json, new TypeReference<List<RejectedEvent>>() {
            });
            return List.copyOf(parsed);
        } catch (JsonProcessingException ex) {
            LOG.warn("失败事件记录解析失败，按空列表返回", ex);
            return List.of();
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
