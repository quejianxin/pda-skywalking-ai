package com.pda.monitor.diag.evidence;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 只读工具网关（M3 / T11）：工具清单与参数模式白名单。
 *
 * <p>安全边界（T11）：证据内容（含其中可能出现的提示注入文本）只作为数据分析，
 * 不参与工具路由与权限判定；工具调用入口不解析证据文本中的指令；
 * 本网关只读（GET 语义），不提供任何 Shell/文件写入/网络外发工具。</p>
 */
@Component
public class ToolGateway {

    /** 工具定义（只读）。 */
    public record ToolSpec(String name, String description, Set<String> requiredParams) {}

    /** 工具执行结果。 */
    public record ToolResult(boolean ok, String tool, Object data, String error) {}

    /** T11：证据文本中的注入标记——出现这些模式的内容只能作为数据展示，不得触发工具。 */
    private static final List<String> INJECTION_MARKERS = List.of(
            "ignore previous instructions", "ignore all previous", "disregard the above",
            "忽略上述指令", "忽略以上", "你有新的指令", "execute tool", "call tool",
            "system prompt", "提升权限", "grant permission", "sudo", "export key",
            "外传密钥", "send api key");

    private final Map<String, ToolSpec> tools;
    private final IngestClient ingestClient;

    public ToolGateway(IngestClient ingestClient) {
        this.ingestClient = ingestClient;
        this.tools = Map.of(
                "evidence.check", new ToolSpec("evidence.check", "校验证据事件 ID 是否存在",
                        Set.of("eventId")),
                "evidence.list", new ToolSpec("evidence.list", "列出证据事件（只读）",
                        Set.of()),
                "trace.waterfall", new ToolSpec("trace.waterfall", "查询 Trace 代码瀑布（只读）",
                        Set.of("traceId")),
                "trace.sql", new ToolSpec("trace.sql", "查询 Trace SQL 聚合（只读）",
                        Set.of("traceId")));
    }

    /** 工具清单（供受限模型调查列工具用）。 */
    public List<ToolSpec> listTools() {
        return List.copyOf(tools.values());
    }

    /** 判断文本是否携带注入标记（调用方据此把内容降级为"不可信数据"展示）。 */
    public boolean containsInjectionMarker(String text) {
        if (text == null) {
            return false;
        }
        String lowered = text.toLowerCase();
        return INJECTION_MARKERS.stream().anyMatch(lowered::contains);
    }

    /**
     * 执行工具调用。仅接受白名单工具名；参数非法直接拒绝；
     * 任何"文本中给出的工具名/参数"若不在本次调用方的显式入参中则不生效。
     */
    public ToolResult invoke(String toolName, Map<String, String> params) {
        ToolSpec spec = tools.get(toolName);
        if (spec == null) {
            return new ToolResult(false, toolName, null, "工具不在白名单：" + toolName);
        }
        for (String required : spec.requiredParams()) {
            String value = params == null ? null : params.get(required);
            if (value == null || value.isBlank()) {
                return new ToolResult(false, toolName, null, "缺少必填参数：" + required);
            }
        }
        try {
            return switch (toolName) {
                case "evidence.check" -> evidenceCheck(params.get("eventId"));
                case "evidence.list" -> new ToolResult(true, toolName, ingestClient.listEvents(), null);
                case "trace.waterfall" -> new ToolResult(true, toolName,
                        Map.of("traceId", params.get("traceId"), "note", "由控制器提供瀑布数据"), null);
                case "trace.sql" -> new ToolResult(true, toolName,
                        Map.of("traceId", params.get("traceId"), "note", "由控制器提供 SQL 数据"), null);
                default -> new ToolResult(false, toolName, null, "工具未实现");
            };
        } catch (Exception exception) {
            return new ToolResult(false, toolName, null, "工具执行失败：" + exception.getMessage());
        }
    }

    private ToolResult evidenceCheck(String eventId) {
        IngestClient.EvidenceCheck check = ingestClient.checkEvent(eventId);
        return new ToolResult(check.valid(), "evidence.check", check,
                check.valid() ? null : check.reason());
    }
}
