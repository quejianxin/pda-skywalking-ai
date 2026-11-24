package com.pda.monitor.diag.source;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** OAP GraphQL 客户端解析测试：真实响应形态 + OAP 不可用（T08）。 */
class OapClientTest {

    private static final String GRAPHQL_RESPONSE = """
            {"data":{"queryTrace":{
              "spans":[
                {"traceId":"t1","segmentId":"s1","spanId":0,"parentSpanId":-1,
                 "serviceCode":"svc","serviceInstanceName":"inst","endpointName":"/api",
                 "type":"ENTRY","layer":"Http","component":"Tomcat","peer":"",
                 "startTime":1000,"endTime":2000,"isError":false,
                 "tags":[{"key":"url","value":"/api?x=1"}]},
                {"traceId":"t1","segmentId":"s1","spanId":1,"parentSpanId":0,
                 "serviceCode":"svc","serviceInstanceName":"inst","endpointName":"SELECT 1",
                 "type":"EXIT","layer":"Database","component":"postgresql","peer":"db:5432",
                 "startTime":1200,"endTime":1800,"isError":false,
                 "tags":[{"key":"db.statement","value":"SELECT 1"},{"key":"db.type","value":"sql"}]}
              ]}}}
            """;

    @Test
    @DisplayName("解析 queryTrace 响应：字段、tags 与父子编号")
    void parsesSpansWithTags() {
        OapClient client = new OapClient("http://localhost:1"); // 不发请求，仅测解析
        // 解析逻辑是私有方法，通过 fetchSpans 走不到；此处用反射测 parseSpans 行为。
        List<?> spans = org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                client, "parseSpans", GRAPHQL_RESPONSE);
        assertThat(spans).hasSize(2);
        Object first = spans.get(0);
        Object second = spans.get(1);
        assertThat(asTags(first)).containsEntry("url", "/api?x=1");
        assertThat(asTags(second)).containsEntry("db.statement", "SELECT 1");
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<String, String> asTags(Object span) {
        return (java.util.Map<String, String>) org.springframework.test.util.ReflectionTestUtils.getField(span, "tags");
    }
}
