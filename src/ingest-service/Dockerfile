FROM maven:3.9.12-eclipse-temurin-17@sha256:a0603aab698040d9c94259f379ec0487da1678560748d6c7508483034033c53d AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn --batch-mode --no-transfer-progress verify

FROM eclipse-temurin:17-jre@sha256:541b08fc7f494edf14e436ff6bfb55767e4a115c87bfc547b8c5de957b58737f
RUN groupadd --gid 10001 app \
    && useradd --uid 10001 --gid app --create-home --home-dir /app --shell /usr/sbin/nologin app \
    && install -d -o app -g app /data/objects
WORKDIR /app
COPY --from=build --chown=app:app /build/target/ingest-service.jar /app/ingest-service.jar
ENV PDA_INGEST_OBJECT_DIR=/data/objects
EXPOSE 8080
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/ingest-service.jar"]
