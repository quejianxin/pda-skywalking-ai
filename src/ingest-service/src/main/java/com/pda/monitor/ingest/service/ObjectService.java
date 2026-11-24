package com.pda.monitor.ingest.service;

import com.pda.monitor.ingest.config.IngestProperties;
import com.pda.monitor.ingest.error.ApiException;
import com.pda.monitor.ingest.error.ErrorCode;
import com.pda.monitor.ingest.model.AuditRecord;
import com.pda.monitor.ingest.model.ObjectRecord;
import com.pda.monitor.ingest.model.ObjectUploadResult;
import com.pda.monitor.ingest.repository.AuditRepository;
import com.pda.monitor.ingest.repository.ObjectRepository;
import com.pda.monitor.ingest.storage.LocalObjectStorage;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 证据包上传、下载与下载审计。
 */
@Service
public class ObjectService {

    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-f]{64}$");

    private final IngestProperties properties;
    private final LocalObjectStorage storage;
    private final ObjectRepository objectRepository;
    private final AuditRepository auditRepository;

    public ObjectService(IngestProperties properties, LocalObjectStorage storage,
                         ObjectRepository objectRepository, AuditRepository auditRepository) {
        this.properties = properties;
        this.storage = storage;
        this.objectRepository = objectRepository;
        this.auditRepository = auditRepository;
    }

    public record DownloadTarget(Resource resource, long sizeBytes) {
    }

    public ObjectUploadResult upload(String objectKey, String checksum, long contentLength, InputStream input) {
        if (contentLength < 0) {
            throw new ApiException(ErrorCode.BAD_BATCH, "contentLength 缺失");
        }
        if (contentLength > properties.maxObjectBytes()) {
            throw new ApiException(ErrorCode.OBJECT_TOO_LARGE, ErrorCode.OBJECT_TOO_LARGE.defaultMessage());
        }
        validateChecksum(checksum);
        Optional<ObjectRecord> existing = objectRepository.find(objectKey);
        if (existing.isPresent() && isSameContent(existing.get(), checksum, objectKey)) {
            storage.verify(input, checksum);
            ObjectRecord record = existing.get();
            return new ObjectUploadResult(objectKey, record.uploadedAt(), record.checksum());
        }
        LocalObjectStorage.StoredObject stored = storage.store(objectKey, input, checksum);
        long now = System.currentTimeMillis();
        objectRepository.save(new ObjectRecord(objectKey, checksum, stored.sizeBytes(), now, null, null));
        return new ObjectUploadResult(objectKey, now, checksum);
    }

    public DownloadTarget download(String objectKey, String callerId) {
        ObjectRecord record = objectRepository.find(objectKey)
                .orElseThrow(() -> new ApiException(ErrorCode.OBJECT_EXPIRED, "对象已过期或不存在"));
        if (record.deletedAt() != null || !storage.fileExists(objectKey)) {
            throw new ApiException(ErrorCode.OBJECT_EXPIRED, "对象已过期或不存在");
        }
        long now = System.currentTimeMillis();
        auditRepository.insert(new AuditRecord(UUID.randomUUID().toString(), objectKey, now,
                callerId == null || callerId.isBlank() ? "unknown" : callerId));
        return new DownloadTarget(new FileSystemResource(storage.pathOf(objectKey)), record.sizeBytes());
    }

    private boolean isSameContent(ObjectRecord record, String checksum, String objectKey) {
        return record.deletedAt() == null && record.checksum().equals(checksum) && storage.fileExists(objectKey);
    }

    private void validateChecksum(String checksum) {
        if (checksum == null || checksum.isBlank()) {
            throw new ApiException(ErrorCode.BAD_BATCH, "checksum 缺失");
        }
        if (!SHA256_PATTERN.matcher(checksum).matches()) {
            throw new ApiException(ErrorCode.CHECKSUM_MISMATCH, "checksum 必须为 64 位小写十六进制 SHA-256");
        }
    }
}
