# ai-agent-harness

基于《从 0 开始构建 Agent Harness》课程的学习实践工程。

**2026-11-30：Python 实现线整体退役**——原 `harness/` 包及 `main.py` / `web.py` / `gui.py` /
`tests/` / `config/` / `demos/` / `web/` 等全部删除（git 历史可查）。现役实现为 Java 平移：

## 现役实现：harness-java

JDK 1.8 + Spring Boot 2.7.18，OkHttp 手写 HTTP 薄客户端（无任何模型 SDK）。

```bash
cd harness-java
mvn test                                   # 单元测试（10 例）
mvn spring-boot:run                        # Web 模式，端口 8000
mvn package -DskipTests
java -jar target/harness-java-0.1.0-SNAPSHOT.jar --config config/config.yaml "任务"
```

- 模块对应关系、Provider/工具/Session/多智能体等子系统说明：`harness-java/README.md`
- 配置：仅 `agnes-3.0-flash`（OpenAI 兼容端点），密钥走 `AGNES_API_KEY` 或
  `harness-java/config/config.yaml`（复制 `config.yaml.example`）

## 历史文档

- `AGENTS.md` — 原 Python 工程的 Agent 行为规范（OpenClaw 身份、工作流、禁止行为）
- `docs/` — 课程笔记与架构文档（`ARCHITECTURE.md`、`USAGE.md`、`QUICKSTART.md`、
  `chapter01/`–`chapter06/`），记录原始 Python 设计；模块与 Java 版的对应关系见
  `harness-java/README.md` 的映射表
- `docs/WORKBUDDY_PARITY.md` — harness-java 与 WorkBuddy 的能力对标评估
  （长任务稳定性差距清单与补齐路线）
