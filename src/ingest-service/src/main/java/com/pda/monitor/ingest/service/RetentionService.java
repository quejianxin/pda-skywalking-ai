package com.pda.monitor.ingest.service;

import com.pda.monitor.ingest.config.IngestProperties;
import com.pda.monitor.ingest.model.BatchRecord;
import com.pda.monitor.ingest.model.ObjectRecord;
import com.pda.monitor.ingest.repository.BatchRepository;
import com.pda.monitor.ingest.repository.CounterRepository;
import com.pda.monitor.ingest.repository.EventRepository;
import com.pda.monitor.ingest.repository.ObjectRepository;
import com.pda.monitor.ingest.storage.LocalObjectStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 留存清理与滞留补偿：
 * LINK-INGEST-02 到期批次置 EXPIRED 并删除对象；
 * LINK-INGEST-04 删除未被引用且超过留存期的孤儿对象；
 * RULE-INGEST-17 RECEIVED 超过 5 分钟的批次置 REJECTED。
 * 单条删除失败不影响状态迁移，记录日志并在下一轮重试。
 */
@Service
public class RetentionService {

    private static final Logger LOG = LoggerFactory.getLogger(RetentionService.class);
    private static final int BATCH_LIMIT = 200;

    private final BatchRepository batchRepository;
    private final EventRepository eventRepository;
    private final ObjectRepository objectRepository;
    private final CounterRepository counterRepository;
    private final LocalObjectStorage storage;
    private final IngestProperties properties;

    public RetentionService(BatchRepository batchRepository, EventRepository eventRepository,
                            ObjectRepository objectRepository, CounterRepository counterRepository,
                            LocalObjectStorage storage, IngestProperties properties) {
        this.batchRepository = batchRepository;
        this.eventRepository = eventRepository;
        this.objectRepository = objectRepository;
        this.counterRepository = counterRepository;
        this.storage = storage;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${pda.ingest.cleanup-interval-ms:3600000}",
            initialDelayString = "${pda.ingest.cleanup-interval-ms:3600000}")
    public void scheduledCleanup() {
        try {
            runCleanup(System.currentTimeMillis());
        } catch (RuntimeException ex) {
            LOG.error("留存清理失败，将在下一周期重试", ex);
        }
    }

    @Scheduled(fixedDelayString = "${pda.ingest.stuck-scan-interval-ms:60000}",
            initialDelayString = "${pda.ingest.stuck-scan-interval-ms:60000}")
    public void scheduledStuckScan() {
        try {
            runStuckScan(System.currentTimeMillis());
        } catch (RuntimeException ex) {
            LOG.error("滞留补偿扫描失败，将在下一周期重试", ex);
        }
    }

    /**
     * 一次完整清理：到期批次与孤儿对象。
     */
    public void runCleanup(long now) {
        expireBatches(now);
        cleanOrphanObjects(now);
    }

    /**
     * 滞留补偿：RECEIVED 超过阈值的批次按失败置 REJECTED，保留批次头并计入拒收数。
     */
    public void runStuckScan(long now) {
        long cutoff = now - properties.receivedTimeoutMs();
        List<BatchRecord> stuck = batchRepository.findStuckReceived(cutoff, BATCH_LIMIT);
        for (BatchRecord batch : stuck) {
            int updated = batchRepository.markRejectedFromReceived(batch.batchId(), "处理滞留超时", 0, "[]", now);
            if (updated == 0) {
                continue;
            }
            eventRepository.deleteByBatch(batch.batchId());
            counterRepository.insertLedger("rejected_batch", "REJECTED", batch.receivedAt(), 1, batch.batchId());
            counterRepository.updateReceivedLedgerStatus(batch.batchId(), "REJECTED");
            LOG.warn("滞留批次已按失败处置：batchId={}", batch.batchId());
        }
    }

    private void expireBatches(long now) {
        List<BatchRecord> candidates = batchRepository.findExpireCandidates(now, BATCH_LIMIT);
        for (BatchRecord batch : candidates) {
            if (batchRepository.markExpired(batch.batchId()) == 0) {
                continue;
            }
            LOG.info("批次留存到期：batchId={}", batch.batchId());
            deleteBatchObjects(batch.batchId(), now);
        }
    }

    private void deleteBatchObjects(String batchId, long now) {
        for (String objectKey : eventRepository.findObjectKeysByBatch(batchId)) {
            if (eventRepository.isObjectReferencedByActiveBatch(objectKey)) {
                continue;
            }
            if (storage.deleteIfExists(objectKey)) {
                objectRepository.markDeleted(objectKey, now, "EXPIRED");
                counterRepository.insertLedger("cleaned_object", null, now, 1, null);
            }
        }
    }

    private void cleanOrphanObjects(long now) {
        long uploadedBefore = now - properties.retentionMs();
        List<ObjectRecord> orphans = objectRepository.findOrphans(uploadedBefore, BATCH_LIMIT);
        for (ObjectRecord orphan : orphans) {
            if (storage.deleteIfExists(orphan.objectKey())) {
                objectRepository.markDeleted(orphan.objectKey(), now, "ORPHAN");
                counterRepository.insertLedger("cleaned_object", null, now, 1, null);
                LOG.info("孤儿证据包已清理：objectKey={}", orphan.objectKey());
            }
        }
    }
}
