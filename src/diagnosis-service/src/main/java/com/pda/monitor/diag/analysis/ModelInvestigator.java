package com.pda.monitor.diag.analysis;

import com.pda.monitor.diag.gov.ConfigRegistry;
import com.pda.monitor.diag.gov.QuotaGuard;
import com.pda.monitor.diag.rule.RuleEngine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 受限模型调查（M3 / T17）：只把规则报告与脱敏 SQL 模板作为证据送给模型。
 *
 * <p>边界：不提供工具调用，不接收原始证据包，不拼接证据文本中的指令；
 * 模型不可用、配额用尽或熔断时跳过调查，规则报告仍然产出（T09）。</p>
 */
@Component
public class ModelInvestigator {

    /** 模型调查结果；available=false 时 summary 为空并给出原因。 */
    public record Investigation(boolean available, String model, String route, String summary,
                                List<String> evidenceRefs, String note) {}

    private static final int MAX_SQL_SAMPLES = 10;
    private static final int MAX_SUMMARY_CHARS = 2000;
    private static final String SYSTEM_PROMPT =
            "你是性能诊断助手。只依据给定证据作答，不调用工具，不猜测缺失数据；"
                    + "输出中文，先结论后依据，最多 200 字。";

    private final QuotaGuard quotaGuard;
    private final String modelUrl;
    private final String modelToken;
    private final HttpClient client;

    public ModelInvestigator(QuotaGuard quotaGuard,
                             @Value("${pda.diag.model-url:}") String modelUrl,
                             @Value("${pda.diag.model-token:}") String modelToken) {
        this.quotaGuard = quotaGuard;
        this.modelUrl = modelUrl == null ? "" : modelUrl.trim();
        this.modelToken = modelToken == null ? "" : modelToken;
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    /** 执行受限模型调查；使用运行创建时冻结的模型/路由（T17）。失败返回 unavailable。 */
    public Investigation investigate(String tenant, RuleEngine.RuleReport report,
                                     List<String> sqlTemplates,
                                     ConfigRegistry.FrozenConfig frozen) {
        if (modelUrl.isEmpty()) {
            return unavailable(report, frozen,
                    "未配置模型端点（PDA_DIAG_MODEL_URL），跳过受限模型调查；规则报告已产出");
        }
        if (!quotaGuard.tryAcquireModelCall(tenant)) {
            return unavailable(report, frozen,
                    "模型调用配额已用尽或处于熔断冷却期，跳过受限模型调查");
        }
        try {
            String summary = callModel(buildPrompt(report, sqlTemplates), frozen.model());
            quotaGuard.recordModelSuccess(tenant);
            return new Investigation(true, frozen.model(), frozen.route(), summary,
                    ruleIds(report), null);
        } catch (Exception exception) {
            quotaGuard.recordModelFailure(tenant);
            return unavailable(report, frozen,
                    "模型调用失败，已回退到规则报告：" + exception.getMessage());
        }
    }

    /** 构造受限提示词：仅规则标识与脱敏 SQL 模板，不发送 finding 细节（可能含原始 SQL）。 */
    static String buildPrompt(RuleEngine.RuleReport report, List<String> sqlTemplates) {
        StringBuilder builder = new StringBuilder(512);
        builder.append("诊断结论与证据：\n");
        for (RuleEngine.Finding finding : report.findings()) {
            builder.append("- [").append(finding.severity()).append("] ")
                    .append(finding.ruleId()).append(' ').append(finding.title()).append('\n');
        }
        if (report.findings().isEmpty()) {
            builder.append("- 未命中规则\n");
        }
        builder.append("SQL 模板（已脱敏）：\n");
        List<String> templates = sqlTemplates == null ? List.of() : sqlTemplates;
        for (int index = 0; index < Math.min(MAX_SQL_SAMPLES, templates.size()); index++) {
            builder.append("- ").append(templates.get(index)).append('\n');
        }
        return builder.toString();
    }

    private String callModel(String prompt, String model) throws Exception {
        String body = """
                {"model":%s,"messages":[{"role":"system","content":%s},{"role":"user","content":%s}],"temperature":0,"max_tokens":400}
                """.formatted(json(model == null ? "none" : model), json(SYSTEM_PROMPT),
                json(prompt));
        HttpRequest request = HttpRequest.newBuilder(URI.create(modelUrl))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + modelToken)
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("模型返回 HTTP " + response.statusCode());
        }
        String summary = extractContent(response.body());
        return summary.length() > MAX_SUMMARY_CHARS
                ? summary.substring(0, MAX_SUMMARY_CHARS) : summary;
    }

    /** 提取 OpenAI 兼容响应 choices[0].message.content。 */
    static String extractContent(String body) {
        int choices = body.indexOf("\"choices\"");
        int content = body.indexOf("\"content\"", Math.max(choices, 0));
        if (content < 0) {
            throw new IllegalStateException("模型响应缺少 content 字段");
        }
        int colon = body.indexOf(':', content);
        int start = body.indexOf('"', colon + 1);
        if (start < 0) {
            throw new IllegalStateException("模型响应 content 字段非法");
        }
        StringBuilder value = new StringBuilder();
        for (int index = start + 1; index < body.length(); index++) {
            char current = body.charAt(index);
            if (current == '\\') {
                index++;
                if (index < body.length()) {
                    value.append(unescape(body.charAt(index)));
                }
                continue;
            }
            if (current == '"') {
                return value.toString();
            }
            value.append(current);
        }
        throw new IllegalStateException("模型响应 content 字段未闭合");
    }

    private static char unescape(char escaped) {
        return switch (escaped) {
            case 'n' -> '\n';
            case 'r' -> '\r';
            case 't' -> '\t';
            default -> escaped;
        };
    }

    private static String json(String raw) {
        StringBuilder builder = new StringBuilder(raw.length() + 2);
        builder.append('"');
        for (char current : raw.toCharArray()) {
            if (current == '"' || current == '\\') {
                builder.append('\\');
            }
            if (current == '\n') {
                builder.append("\\n");
                continue;
            }
            if (current == '\r') {
                builder.append("\\r");
                continue;
            }
            builder.append(current);
        }
        return builder.append('"').toString();
    }

    private Investigation unavailable(RuleEngine.RuleReport report,
                                      ConfigRegistry.FrozenConfig frozen, String note) {
        return new Investigation(false, frozen.model(), frozen.route(), null, ruleIds(report), note);
    }

    private static List<String> ruleIds(RuleEngine.RuleReport report) {
        List<String> ids = new ArrayList<>();
        for (RuleEngine.Finding finding : report.findings()) {
            if (!ids.contains(finding.ruleId())) {
                ids.add(finding.ruleId());
            }
        }
        return List.copyOf(ids);
    }
}
