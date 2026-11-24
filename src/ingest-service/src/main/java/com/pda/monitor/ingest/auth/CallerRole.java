package com.pda.monitor.ingest.auth;

/**
 * 接口所需的最小权限角色。G1 只区分上报与查询两类令牌。
 */
public enum CallerRole {

    COLLECTOR("collector"),
    OPS("ops");

    private final String callerId;

    CallerRole(String callerId) {
        this.callerId = callerId;
    }

    public String callerId() {
        return callerId;
    }
}
