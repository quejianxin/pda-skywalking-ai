package com.pda.monitor.ingest;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 证据接入服务入口。
 */
@EnableScheduling
@ConfigurationPropertiesScan
@SpringBootApplication
public class IngestApplication {

    public static void main(String[] args) {
        // 对象键整体编码后以单个路径段传输，允许容器解码 %2F
        System.setProperty("org.apache.tomcat.util.buf.UDecoder.ALLOW_ENCODED_SLASH", "true");
        SpringApplication.run(IngestApplication.class, args);
    }
}
