# M2 诊断服务镜像：只读 OAP 的关系图查询服务。
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY target/diagnosis-service.jar /app/diagnosis-service.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/diagnosis-service.jar"]
