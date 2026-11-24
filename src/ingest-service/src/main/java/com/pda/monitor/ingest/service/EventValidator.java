package com.pda.monitor.ingest.service;

import com.pda.monitor.ingest.model.EventRequest;
import com.pda.monitor.ingest.model.ObjectRecord;
import com.pda.monitor.ingest.repository.ObjectRepository;
import com.pda.monitor.ingest.storage.LocalObjectStorage;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 事件逐条校验：必填、枚举、长度与对象引用。
 */
@Component
public class EventValidator {

    private static final Set<String> EVENT_TYPES = Set.of("入口", "方法", "SQL", "触发", "导出", "状态收敛");
    private static final Set<String> NODE_STATUSES = Set.of("RUNNING", "COMPLETED", "UNKNOWN_END");
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-f]{64}$");
    private static final String TRACE_MISSING = "TRACE_MISSING";

    private final ObjectRepository objectRepository;
    private final LocalObjectStorage storage;

    public EventValidator(ObjectRepository objectRepository, LocalObjectStorage storage) {
        this.objectRepository = objectRepository;
        this.storage = storage;
    }

    /**
     * 返回事件失败原因；合法时返回空。
     */
    public Optional<String> validate(EventRequest event) {
        if (event == null) {
            return Optional.of("事件为空");
        }
        if (event.eventId() == null || !UUID_PATTERN.matcher(event.eventId()).matches()) {
            return Optional.of("eventId 缺失或格式非法");
        }
        if (event.nodeId() == null || event.nodeId().isBlank() || event.nodeId().length() > 128) {
            return Optional.of("nodeId 缺失或长度非法");
        }
        if (event.eventType() == null || !EVENT_TYPES.contains(event.eventType())) {
            return Optional.of("eventType 缺失或枚举非法");
        }
        if (event.occurredAt() == null || event.occurredAt() < 0) {
            return Optional.of("occurredAt 缺失或非法");
        }
        if (event.status() == null || !NODE_STATUSES.contains(event.status())) {
            return Optional.of("status 缺失或枚举非法");
        }
        Optional<String> traceError = validateTrace(event.traceId());
        if (traceError.isPresent()) {
            return traceError;
        }
        Optional<String> spanError = validateSpan(event.spanId());
        if (spanError.isPresent()) {
            return spanError;
        }
        if (event.sqlTemplate() != null && event.sqlTemplate().length() > 2048) {
            return Optional.of("sqlTemplate 长度超过限制");
        }
        return validateObjectReference(event);
    }

    private Optional<String> validateTrace(String traceId) {
        if (traceId == null || traceId.isBlank() || TRACE_MISSING.equals(traceId)) {
            return Optional.empty();
        }
        if (traceId.length() < 32 || traceId.length() > 64) {
            return Optional.of("traceId 长度非法");
        }
        return Optional.empty();
    }

    private Optional<String> validateSpan(String spanId) {
        if (spanId == null || spanId.isBlank() || TRACE_MISSING.equals(spanId)) {
            return Optional.empty();
        }
        // SkyWalking traceSegmentId 形如 "<agentName>.<seq>.<ts><seq>"，最长约 60+ 字符。
        if (spanId.length() < 16 || spanId.length() > 128) {
            return Optional.of("spanId 长度非法");
        }
        return Optional.empty();
    }

    private Optional<String> validateObjectReference(EventRequest event) {
        if (event.payloadRef() == null || event.payloadRef().isBlank()) {
            return Optional.empty();
        }
        if (event.payloadRef().length() > 512) {
            return Optional.of("payloadRef 长度超过限制");
        }
        if (event.checksum() == null || !SHA256_PATTERN.matcher(event.checksum()).matches()) {
            return Optional.of("payloadRef 对象的 checksum 缺失或格式非法");
        }
        Optional<ObjectRecord> object = objectRepository.find(event.payloadRef());
        if (object.isEmpty() || object.get().deletedAt() != null || !storage.fileExists(event.payloadRef())) {
            return Optional.of("payloadRef 对象不存在或已过期");
        }
        if (!object.get().checksum().equals(event.checksum())) {
            return Optional.of("payloadRef 对象的 checksum 不一致");
        }
        return Optional.empty();
    }
}
