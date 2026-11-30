package com.openclaw.harness;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * OpenClaw Agent Harness — Java 版启动入口。
 *
 * <p>对应 Python 版 {@code main.py} / {@code web.py}：Web 模式默认启动
 * （http://localhost:8000/swagger-ui.html）；CLI 模式见 {@code com.openclaw.harness.cli.Cli}。</p>
 */
@SpringBootApplication
public class HarnessApplication {

    public static void main(String[] args) {
        SpringApplication.run(HarnessApplication.class, args);
    }
}
