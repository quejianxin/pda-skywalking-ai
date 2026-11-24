package com.pda.monitor.diag;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * PDA-DIAG 服务入口：只读关系图与诊断查询，无写入接口。
 */
@SpringBootApplication
public class DiagnosisApplication {

    public static void main(String[] args) {
        SpringApplication.run(DiagnosisApplication.class, args);
    }
}
