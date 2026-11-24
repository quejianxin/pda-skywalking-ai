package com.pda.monitor.ingest.service;

import com.pda.monitor.ingest.config.IngestProperties;
import com.pda.monitor.ingest.error.ApiException;
import com.pda.monitor.ingest.error.ErrorCode;
import com.pda.monitor.ingest.model.StatsResponse;
import com.pda.monitor.ingest.repository.CounterRepository;
import org.springframework.stereotype.Service;

/**
 * 接入五项累计计数。清理对象数不受 batchStatus 过滤影响。
 */
@Service
public class StatsService {

    private final CounterRepository counterRepository;
    private final IngestProperties properties;

    public StatsService(CounterRepository counterRepository, IngestProperties properties) {
        this.counterRepository = counterRepository;
        this.properties = properties;
    }

    public StatsResponse stats(Long from, Long to, String batchStatus) {
        QueryRules.validateStatus(batchStatus);
        QueryRules.validateRange(from, to);
        long start = System.currentTimeMillis();
        String status = batchStatus == null || batchStatus.isBlank() ? null : batchStatus;
        long receivedBatch = counterRepository.sum("received_batch", from, to, status);
        long receivedEvent = counterRepository.sum("received_event", from, to, status);
        long failedEvent = counterRepository.sum("failed_event", from, to, status);
        long rejectedBatch = counterRepository.sum("rejected_batch", from, to, status);
        long cleanedObject = counterRepository.sum("cleaned_object", from, to, null);
        if (System.currentTimeMillis() - start > properties.queryTimeoutMs()) {
            throw new ApiException(ErrorCode.QUERY_TIMEOUT, ErrorCode.QUERY_TIMEOUT.defaultMessage());
        }
        return new StatsResponse(receivedBatch, receivedEvent, failedEvent, rejectedBatch, cleanedObject);
    }
}
