package com.pda.monitor.ingest.web;

import com.pda.monitor.ingest.auth.TokenAuthFilter;
import com.pda.monitor.ingest.model.ObjectUploadResult;
import com.pda.monitor.ingest.service.ObjectService;
import com.pda.monitor.ingest.storage.ObjectKeyResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;

/**
 * 证据包上传与下载（CTR-INGEST-03 / OP-INGEST-03、OP-INGEST-04）。
 */
@RestController
public class ObjectController {

    private final ObjectService objectService;
    private final ObjectKeyResolver objectKeyResolver;

    public ObjectController(ObjectService objectService, ObjectKeyResolver objectKeyResolver) {
        this.objectService = objectService;
        this.objectKeyResolver = objectKeyResolver;
    }

    @PutMapping("/evidence/objects/**")
    public ObjectUploadResult upload(@RequestParam(value = "checksum", required = false) String checksum,
                                     HttpServletRequest request) throws IOException {
        String objectKey = objectKeyResolver.resolve(request);
        long contentLength = request.getContentLengthLong();
        try (InputStream input = request.getInputStream()) {
            return objectService.upload(objectKey, checksum, contentLength, input);
        }
    }

    @GetMapping("/evidence/objects/**")
    public ResponseEntity<Resource> download(HttpServletRequest request) {
        String objectKey = objectKeyResolver.resolve(request);
        String callerId = (String) request.getAttribute(TokenAuthFilter.CALLER_ID_ATTR);
        ObjectService.DownloadTarget target = objectService.download(objectKey, callerId);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(target.sizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment")
                .body(target.resource());
    }
}
