# harness-java

ai-agent-harness（Python 版 OpenClaw Agent Harness）的 **Java 平移**：JDK 1.8 + Spring Boot 2.7.18。
延续 Python 版「无模型 SDK、全部手写 HTTP 薄客户端」的口径——所有模型调用均为 OkHttp + Jackson 裸 HTTP，
无 openai/anthropic SDK、无 Spring AI（与 `ai-rag-self-engineering/ownrag-java` 同口径）。

## 模块对应关系

| Python 版 | Java 版 |
|---|---|
| `harness/main_loop.py` | `loop/MainLoop.java`（Think→Act→Observe，同步实现）+ `StatefulMainLoop.java` |
| `harness/message.py` | `model/Message.java`、`MessageRole.java`、`Conversation.java` |
| `harness/provider/*` | `provider/BaseProvider.java`、`OpenAiCompatProvider.java`、`ClaudeProvider.java`、`ProviderFactory.java` |
| `harness/tools/*` | `tools/ToolRegistry.java`、`ToolDefinition.java`、`FilesystemTools.java`、`ShellTool.java`（run_command） |
| `harness/session/manager.py` | `session/SessionManager.java`（session.json + messages.jsonl + checkpoint.json） |
| `harness/cost_tracker.py` | `cost/CostTracker.java` |
| `harness/tracer.py` | `tracer/Tracer.java`（JSONL Span） |
| `harness/context_compactor.py` | `compactor/ContextCompactor.java`（阶梯降级） |
| `harness/middleware.py` | `middleware/Middleware.java`、`MiddlewareChain.java` |
| `harness/subagent.py` | `subagent/Subagent.java`（隔离上下文 + 工具裁剪 + 超时） |
| `harness/multi_agent.py` | `multiagent/MultiAgent.java`（Orchestrator 规划 → 并发 Worker → 汇总） |
| `harness/memory_manager.py` | `memory/MemoryManager.java`（文件持久化五类记忆） |
| `harness/system_reminders.py` | `reminder/SystemReminders.java`（防死循环检测） |
| `harness/prompt/builder.py` | `prompt/PromptBuilder.java`（AGENTS.md/IDENTITY.md 片段组装） |
| `main.py` / `web.py` | `cli/Cli.java` / `web/*Controller.java`（REST + SSE） |

Java 版对 asyncio 的处理：主循环为同步实现（`MainLoop.run`），并发工具调用用线程池
（`ToolRegistry.dispatchParallel` / `MainLoop.executeToolsParallel`），多智能体并发同理。

## 快速开始

```bash
# 编译 + 测试（22 例）
mvn test

# Web 模式（端口 8000）——密钥：环境变量 AGNES_API_KEY，或改 application.yml
mvn spring-boot:run
#   POST /api/chat           同步执行 {"message": "...", "session_id": "..."}
#   POST /api/chat/stream    SSE 流式（turn_start / tool_call / tool_result /
#                             token_delta / token_update / compaction / checkpoint / done）
#   GET  /api/tools          列出工具定义
#   POST /api/tools/{name}   手动调用工具（调试）
#   GET  /api/sessions       会话列表；GET /api/sessions/{id}/messages

# CLI 模式（单次任务 / 交互模式 / 检查点续跑）
mvn spring-boot:run -Dspring-boot.run.arguments="--config config/config.yaml 读取 pom.xml"
# 或打包后：
mvn package -DskipTests
java -jar target/harness-java-0.1.0-SNAPSHOT.jar --config config/config.yaml "任务描述"
java -jar target/harness-java-0.1.0-SNAPSHOT.jar --resume <session-id>   # 从检查点续跑
```

## Web 前端（web-ui/，Vue 3 + Element Plus）

Python 版有 `gui.py`（PyQt6 桌面端），Java 版补齐了同角色的 Web 控制台——
技术栈：Vue 3（Composition API）+ Vite + TypeScript + Element Plus + Pinia + Vue Router。

```bash
cd web-ui
npm install

# 开发模式（vite dev server，/api 代理到 8000）
npm run dev          # http://localhost:5173

# 生产构建 + 拷入后端静态目录（之后 mvn spring-boot:run 直接伺服）
npm run build:all    # = vite build + copy:dist → src/main/resources/static
```

构建完成后 `mvn spring-boot:run`，浏览器打开 **http://localhost:8000/** 即可（SPA 与 API 同源，无需 CORS）。

页面：

| 路由 | 功能 |
|---|---|
| `#/chat` | 对话页：token 级流式渲染（token_delta 逐字追加）、工具调用/结果折叠块（tool_call/tool_result）、轮次分隔、压缩/检查点系统提示、实时与最终统计栏、会话选择（新会话或续接已有 session_id） |
| `#/tools` | 工具表：名称/说明/必填参数；「调试调用」弹窗按 schema 生成示例参数，手动 invoke 看结果 |
| `#/sessions` | 会话表：轮次/tokens/创建时间；抽屉查看消息历史（role 时间线） |

SSE 走 `fetch + ReadableStream` 手解（EventSource 只支持 GET，POST 流式需自解帧），
帧格式与后端 `SseEmitter` 对齐：`event: <name>` + `data: <json>`，空行分隔。

CLI 工具集：FilesystemTools（list_dir/read_file/write_file/edit_file）+ ShellTool
（`run_command`：workspace 内执行、cwd 越界拒绝、300s 超时强杀、8000 字符截断）。
危险命令（`rm -rf /`、`del /s /q C:\`、`git push --force` 等）由 `ShellGuardMiddleware`
在工具调用前拦截——命令不执行，拦截说明回传给 LLM。

长任务三件套（CLI/Web 双入口均已接线）：

- **自动压缩**：每轮 Think 前按用量比阶梯降级（system + 摘要 + 最近 N 轮），发 `compaction` 事件
- **循环内检查点**：每轮结束 messages 落盘 `checkpoint.json`，`--resume <session-id>` 续跑不重做已完成工作
- **token 级流式**：Provider 支持时边收边发 `token_delta`（OpenAI 兼容 / Claude SSE 均已实现）

配置二选一（后者优先）：

1. `src/main/resources/application.yml` 的 `harness.*` 段（Web 模式）
2. `config/config.yaml`（复制 `config/config.yaml.example` 后填 key；`${ENV_VAR}` 展开为环境变量，
   与 Python 版 `load_provider_from_yaml` 同口径）

当前仅保留 **agnes-3.0-flash** 一个模型（OpenAI 兼容端点 `https://apihub.agnes-ai.com/v1`，
密钥环境变量 `AGNES_API_KEY`）。`ProviderFactory` 仍内置 claude/doubao/qwen/deepseek/spark/
volcengine_plan 等类型，按需在配置里加回即可。

## 当前状态

- 核心主循环、Provider 抽象与工厂、工具注册表/分发/并发（含 `ShellTool`/`run_command`）、Session（含循环内检查点）、
  Cost、Tracer、Compaction（已接入主循环）、Middleware（含 ShellGuard 危险命令拦截）、Subagent（结果摘要化回传）、
  MultiAgent、Memory、SystemReminders、PromptBuilder 均已实现，`mvn test` 22 例全绿。
- 长任务三件套（自动压缩 / 循环内检查点 / token 级流式）已在 CLI 与 Web 双入口接线，详见
  `../docs/WORKBUDDY_PARITY.md`（2026-11-30 补齐完成）。
- Python 版中依赖外部服务的部分（飞书审批集成 `integrations/feishu.py`、Coding Plan 集成
  `integrations/coding.py`）未平移——按需再移植。
- `gui.py`（PyQt6 桌面端）无 Java 对应物，功能由 `web-ui/`（Vue 3 + Element Plus Web 控制台）替代：
  对话（流式 + 工具块）/ 工具调试 / 会话历史三页，`npm run build:all` 后由后端同源伺服。
- 已知限制：Windows 上超时强杀只杀直接子进程，被强杀命令派生的外部程序（如 `ping`）会短暂存活并占住
  cwd（JDK 8 无 `Process.pid()`，整树强杀需外部协助）。
