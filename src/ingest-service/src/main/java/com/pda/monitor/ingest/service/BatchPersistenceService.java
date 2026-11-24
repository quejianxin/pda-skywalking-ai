package com.pda.monitor.ingest.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pda.monitor.ingest.model.BatchRecord;
import com.pda.monitor.ingest.model.RejectedEvent;
import com.pda.monitor.ingest.model.StoredEvent;
import com.pda.monitor.ingest.repository.BatchRepository;
import com.pda.monitor.ingest.repository.CounterRepository;
import com.pda.monitor.ingest.repository.EventRepository;
import com.pda.monitor.ingest.repository.NodeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 批次落库事务：事件、节点状态、批次终态与计数要么全部生效，要么全部回滚。
 */
@Service
public class BatchPersistenceService {

    private static final int MAX_REASON_LENGTH = 512;

    private final BatchRepository batchRepository;
    private final EventRepository eventRepository;
    private final NodeRepository nodeRepository;
    private final CounterRepository counterRepository;
    private final ObjectMapper objectMapper;

    public BatchPersistenceService(BatchRepository batchRepository, EventRepository eventRepository,
                                   NodeRepository nodeRepository, CounterRepository counterRepository,
                                   ObjectMapper objectMapper) {
        this.batchRepository = batchRepository;
        this.eventRepository = eventRepository;
        this.nodeRepository = nodeRepository;
        this.counterRepository = counterRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void persistSuccess(BatchRecord claim, List<StoredEvent> events, int skipped,
                               List<RejectedEvent> rejected, String finalStatus, long now) {
        for (StoredEvent event : events) {
            eventRepository.insert(event);
            nodeRepository.apply(event);
        }
        batchRepository.updateFinal(claim.batchId(), finalStatus, events.size(), skipped, rejected.size(),
                toJson(rejected), now);
        if (!events.isEmpty()) {
            counterRepository.insertLedger("received_event", finalStatus, claim.receivedAt(), events.size(),
                    claim.batchId());
        }
        if (!rejected.isEmpty()) {
            counterRepository.insertLedger("failed_event", finalStatus, claim.receivedAt(), rejected.size(),
                    claim.batchId());
        }
        counterRepository.updateReceivedLedgerStatus(claim.batchId(), finalStatus);
    }

    @Transactional
    public void persistRejected(BatchRecord claim, List<RejectedEvent> rejected, String reason, long now) {
        batchRepository.markRejectedFromReceived(claim.batchId(), truncate(reason), rejected.size(),
                toJson(rejected), now);
        if (!rejected.isEmpty()) {
            counterRepository.insertLedger("failed_event", "REJECTED", claim.receivedAt(), rejected.size(),
                    claim.batchId());
        }
        counterRepository.insertLedger("rejected_batch", "REJECTED", claim.receivedAt(), 1, claim.batchId());
        counterRepository.updateReceivedLedgerStatus(claim.batchId(), "REJECTED");
    }

    private String toJson(List<RejectedEvent> rejected) {
        try {
            return objectMapper.writeValueAsString(rejected);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("失败事件序列化失败", ex);
        }
    }

    private String truncate(String reason) {
        if (reason == null) {
            return null;
        }
        return reason.length() <= MAX_REASON_LENGTH ? reason : reason.substring(0, MAX_REASON_LENGTH);
    }
}
