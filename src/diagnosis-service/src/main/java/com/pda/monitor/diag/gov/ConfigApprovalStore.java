package com.pda.monitor.diag.gov;

import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 配置审批（M4）：路由/模型变更先提交申请，管理员批准后才生效。
 *
 * <p>状态机：PENDING →（批准）APPROVED 或（驳回）REJECTED。批准时调用
 * {@link ConfigRegistry#switchRoute}，只影响后续新运行，不修改已冻结快照。</p>
 */
@Component
public class ConfigApprovalStore {

    /** 配置变更申请。 */
    public record ChangeRequest(String requestId, String route, String model, String requestedBy,
                                String status, long createdAtMs, String decidedBy, String note) {}

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";
    private static final int MAX_REQUESTS = 500;

    private final ConfigRegistry configRegistry;
    private final Map<String, ChangeRequest> requests = new ConcurrentHashMap<>();

    public ConfigApprovalStore(ConfigRegistry configRegistry) {
        this.configRegistry = configRegistry;
    }

    public synchronized ChangeRequest create(String route, String model, String requestedBy) {
        if ((route == null || route.isBlank()) && (model == null || model.isBlank())) {
            throw new IllegalArgumentException("路由与模型至少填写一项");
        }
        String requestId = UUID.randomUUID().toString();
        ChangeRequest request = new ChangeRequest(requestId, route, model, requestedBy,
                STATUS_PENDING, System.currentTimeMillis(), null, null);
        requests.put(requestId, request);
        pruneRequests();
        return request;
    }

    /** 批准并应用变更；状态迁移与生效在同一临界区完成。 */
    public synchronized ChangeRequest approve(String requestId, String decidedBy) {
        ChangeRequest request = requirePending(requestId);
        configRegistry.switchRoute(request.route(), request.model());
        ChangeRequest approved = new ChangeRequest(request.requestId(), request.route(),
                request.model(), request.requestedBy(), STATUS_APPROVED,
                request.createdAtMs(), decidedBy, "已批准并生效，只影响后续新运行");
        requests.put(requestId, approved);
        return approved;
    }

    /** 驳回申请，不改变当前配置。 */
    public synchronized ChangeRequest reject(String requestId, String decidedBy, String note) {
        ChangeRequest request = requirePending(requestId);
        ChangeRequest rejected = new ChangeRequest(request.requestId(), request.route(),
                request.model(), request.requestedBy(), STATUS_REJECTED,
                request.createdAtMs(), decidedBy, note == null ? "已驳回" : note);
        requests.put(requestId, rejected);
        return rejected;
    }

    public List<ChangeRequest> list() {
        return requests.values().stream()
                .sorted(Comparator.comparingLong(ChangeRequest::createdAtMs).reversed())
                .toList();
    }

    private ChangeRequest requirePending(String requestId) {
        ChangeRequest request = requests.get(requestId);
        if (request == null) {
            throw new IllegalArgumentException("配置申请不存在：" + requestId);
        }
        if (!STATUS_PENDING.equals(request.status())) {
            throw new IllegalStateException("申请已处理：" + request.status());
        }
        return request;
    }

    /** 只保留最近 MAX_REQUESTS 条申请，避免内存无界增长。 */
    private void pruneRequests() {
        while (requests.size() > MAX_REQUESTS) {
            requests.values().stream()
                    .min(Comparator.comparingLong(ChangeRequest::createdAtMs))
                    .map(ChangeRequest::requestId)
                    .ifPresent(requests::remove);
        }
    }
}
