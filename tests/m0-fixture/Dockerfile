FROM apache/skywalking-java-agent:9.8.0-java17@sha256:b82b7700d28fdeccef207aeb64a05e34d90110cf44c095965250fd4ced0ac942 AS agent
FROM maven:3.9.12-eclipse-temurin-17@sha256:a0603aab698040d9c94259f379ec0487da1678560748d6c7508483034033c53d AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn --batch-mode --no-transfer-progress verify

# PDA-PROBE 采集扩展（SkyWalking 插件，源码经命名上下文 probe-extension 提供）。
FROM maven:3.9.12-eclipse-temurin-17@sha256:a0603aab698040d9c94259f379ec0487da1678560748d6c7508483034033c53d AS probe
WORKDIR /build
COPY --from=probe-extension pom.xml .
COPY --from=probe-extension src ./src
RUN --mount=type=cache,target=/root/.m2 mvn --batch-mode --no-transfer-progress package -DskipTests

FROM tomcat:10.1.55-jdk17-temurin@sha256:aa750166c4039309e229ff89ae3721041076855a7d07b257dc52418251732bd5
COPY --from=agent --chown=10001:10001 /skywalking/agent /skywalking/agent
COPY --from=build --chown=10001:10001 /build/target/m0-fixture.war /usr/local/tomcat/webapps/ROOT.war
COPY --from=probe --chown=10001:10001 /build/target/pda-probe-extension.jar /skywalking/agent/plugins/
RUN mv /skywalking/agent/optional-plugins/apm-trace-ignore-plugin-9.8.0.jar /skywalking/agent/plugins/ \
    && install -d -o 10001 -g 10001 "$CATALINA_HOME/conf/Catalina/localhost" \
    && chown -R 10001:10001 "$CATALINA_HOME/logs" "$CATALINA_HOME/temp" "$CATALINA_HOME/work" "$CATALINA_HOME/webapps"
USER 10001:10001
