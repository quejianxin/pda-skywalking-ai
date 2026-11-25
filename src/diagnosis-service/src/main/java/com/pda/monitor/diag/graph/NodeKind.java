package com.pda.monitor.diag.graph;

/**
 * 瀑布节点类型（T03：区分 JDBC 连接池等待与 SQL 服务端执行）。
 * 分类依据 Span 的 layer/component；无法判定时归 UNKNOWN 并保留原始值。
 */
public enum NodeKind {
    /** 入口（Tomcat 等）。 */
    ENTRY,
    /** 业务方法/内部 Span。 */
    LOCAL,
    /** 远程调用出口（HTTP/RPC）。 */
    REMOTE,
    /** SQL 服务端执行（layer=Database 或 component=postgresql/jdbc 等）。 */
    DATABASE,
    /** 连接池等待（component=hikaricp 等，SkyWalking 连接池插件标记）。 */
    POOL_WAIT,
    /** 数据库锁等待（T04：同时具备锁信号与数据库会话证据）。 */
    LOCK_WAIT,
    /** 未识别类型。 */
    UNKNOWN
}
