package com.pda.monitor.diag.web;

import com.pda.monitor.diag.analysis.AlertStore;
import com.pda.monitor.diag.analysis.AnalysisService;
import com.pda.monitor.diag.gov.AuthService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * 异步分析与告警接口（M3）：提交任务、查询报告、人工反馈、告警确认。
 */
@RestController
public class AnalysisController {

    private final AnalysisService analysisService;
    private final AlertStore alertStore;

    public AnalysisController(AnalysisService analysisService, AlertStore alertStore) {
        this.analysisService = analysisService;
        this.alertStore = alertStore;
    }

    /** 提交分析任务（异步）。 */
    @PostMapping("/diagnosis/analysis/runs")
    public AnalysisService.AnalysisJob start(
            @RequestBody(required = false) Map<String, String> request,
            @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AuthService.Principal principal) {
        try {
            return analysisService.start(request == null ? null : request.get("traceId"),
                    tenantOf(principal));
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        } catch (IllegalStateException exception) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, exception.getMessage());
        }
    }

    @GetMapping("/diagnosis/analysis/runs")
    public List<AnalysisService.AnalysisJob> list(
            @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AuthService.Principal principal) {
        return analysisService.list(tenantOf(principal), isAdmin(principal));
    }

    @GetMapping("/diagnosis/analysis/runs/{jobId}")
    public AnalysisService.AnalysisJob get(@PathVariable String jobId,
                                           @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
                                           AuthService.Principal principal) {
        AnalysisService.AnalysisJob job =
                analysisService.get(jobId, tenantOf(principal), isAdmin(principal));
        if (job == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "分析任务不存在");
        }
        return job;
    }

    /** 人工反馈：useful / not_useful；跨租户按不存在处理。 */
    @PostMapping("/diagnosis/analysis/runs/{jobId}/feedback")
    public AnalysisService.Feedback feedback(@PathVariable String jobId,
                                             @RequestBody(required = false)
                                             Map<String, String> request,
                                             @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
                                             AuthService.Principal principal) {
        try {
            return analysisService.feedback(jobId, request == null ? null : request.get("rating"),
                    request == null ? null : request.get("comment"),
                    tenantOf(principal), isAdmin(principal));
        } catch (IllegalArgumentException exception) {
            HttpStatus status = exception.getMessage() != null
                    && exception.getMessage().startsWith("分析任务不存在")
                    ? HttpStatus.NOT_FOUND : HttpStatus.BAD_REQUEST;
            throw new ResponseStatusException(status, exception.getMessage());
        }
    }

    @GetMapping("/diagnosis/analysis/feedback")
    public List<AnalysisService.Feedback> feedbackList(
            @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
            AuthService.Principal principal) {
        return analysisService.feedbackList(tenantOf(principal), isAdmin(principal));
    }

    @GetMapping("/diagnosis/alerts")
    public List<AlertStore.Alert> alerts(@RequestParam(defaultValue = "50") int limit,
                                         @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
                                         AuthService.Principal principal) {
        return alertStore.list(tenantOf(principal), isAdmin(principal), limit);
    }

    @PostMapping("/diagnosis/alerts/{alertId}/ack")
    public AlertStore.Alert acknowledge(@PathVariable String alertId,
                                        @RequestAttribute(name = AuthInterceptor.PRINCIPAL_ATTRIBUTE, required = false)
                                        AuthService.Principal principal) {
        AlertStore.Alert alert = alertStore.acknowledge(alertId, tenantOf(principal),
                isAdmin(principal));
        if (alert == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "告警不存在");
        }
        return alert;
    }

    private static String tenantOf(AuthService.Principal principal) {
        return principal == null ? AuthService.LOCAL_TENANT : principal.tenant();
    }

    private static boolean isAdmin(AuthService.Principal principal) {
        return principal != null && AuthService.ROLE_ADMIN.equals(principal.role());
    }
}
