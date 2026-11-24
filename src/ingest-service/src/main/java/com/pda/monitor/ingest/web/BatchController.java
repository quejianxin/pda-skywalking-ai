package com.pda.monitor.ingest.web;

import com.pda.monitor.ingest.config.IngestProperties;
import com.pda.monitor.ingest.error.ApiException;
import com.pda.monitor.ingest.error.ErrorCode;
import com.pda.monitor.ingest.model.BatchRequest;
import com.pda.monitor.ingest.model.BatchResult;
import com.pda.monitor.ingest.service.BatchService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 证据批次接收（CTR-INGEST-01 / OP-INGEST-01）。
 */
@RestController
public class BatchController {

    private static final String RECEIVED = "RECEIVED";

    private final BatchService batchService;
    private final IngestProperties properties;

    public BatchController(BatchService batchService, IngestProperties properties) {
        this.batchService = batchService;
        this.properties = properties;
    }

    @PostMapping("/evidence/batches")
    public ResponseEntity<BatchResult> submit(@RequestBody BatchRequest request, HttpServletRequest httpRequest) {
        long contentLength = httpRequest.getContentLengthLong();
        if (contentLength > properties.maxBatchBytes()) {
            throw new ApiException(ErrorCode.BATCH_TOO_LARGE, ErrorCode.BATCH_TOO_LARGE.defaultMessage());
        }
        BatchResult result = batchService.ingest(request);
        if (RECEIVED.equals(result.batchStatus())) {
            return ResponseEntity.status(202).body(result);
        }
        return ResponseEntity.ok(result);
    }
}
