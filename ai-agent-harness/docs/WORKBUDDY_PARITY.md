# harness-java 与 WorkBuddy 能力对标评估

> 评估时间：2026-11-30。评估对象：`ai-agent-harness/harness-java/`（现役实现，JDK 1.8 + Spring Boot 2.7.18）。
> 对标基准：WorkBuddy（本 IDE 的 Agent 运行时）——其长任务目前稳定运行，是「长任务稳定性」的实测标杆。
>
> **2026-11-30 更新：下述第三节的五项补齐已全部完成并通过测试（22 例全绿）。**
> 本文保留原始差距分析作为决策记录；当前状态以各节 ✅ 标记为准。

## 结论（先说答案）

**补齐完成。** 原评估的「差三块关键拼图」（shell 工具、接入主循环的自动压缩、断点续跑）已全部接线，
另两项（token 级流式、子任务结果摘要化）同期完成。harness-java 达到 WorkBuddy 在 CLI/服务形态下的
长任务稳定性；MCP/浏览器等外围能力不在 Harness 层，是工具层可插拔补充，不构成架构差距。

## 一、长任务稳定性的来源拆解

WorkBuddy 长任务稳定，靠的不是单一机制，而是四层防线叠加：

| 防线 | 作用 | harness-java 现状 |
|---|---|---|
| 1. 上下文自动压缩 | 上下文涨满前阶梯降级（保留 system + 最近 N 轮 + 远端摘要），避免爆窗口 | ✅ `MainLoop.run()` 每轮 Think 前 `applyCompaction()`：用量比超 `compactionThreshold` 自动 `compact()`，发 `compaction`/`compaction_done` 事件 |
| 2. 断点/续跑 | 任务中断后可从检查点恢复，不重做已完成的工作 | ✅ 每轮结束 `Session.saveCheckpoint(messages)` 落盘 checkpoint.json；CLI `--resume <session-id>` 加载检查点续跑（`initMessages` 跳过新 user 消息） |
| 3. 终止与熔断 | max_turns、token 预算、错误计数、协作式 stop | ✅ `MainLoop` 全部具备（`LoopStats`/`LoopResult`/预算超限文案口径一致） |
| 4. 死循环检测 | 重复执行/振荡检测，注入干预提示 | ✅ `SystemReminders`（REPETITION/OSCILLATION 检测 + 干预文案） |

## 二、逐项能力对照

### ✅ 已对齐（架构级）

| WorkBuddy 能力 | harness-java 对应物 | 备注 |
|---|---|---|
| Think→Act→Observe 主循环 | `loop/MainLoop.java` | 同步实现；事件系统 `on()/off()/emit()` 与 Python 版一致 |
| 多 Provider 抽象（策略+工厂） | `provider/BaseProvider` + `ProviderFactory` + `OpenAiCompatProvider`/`ClaudeProvider` | 当前仅配 agnes-3.0-flash；claude/doubao/qwen/deepseek/spark/volcengine_plan 工厂分支仍在 |
| 工具注册表（装饰器→注册、JSON Schema、并发分发） | `tools/ToolRegistry.java` | `dispatchParallel` 线程池并发；`dispatchSafe` 返回 success/error |
| 文件读取/编辑工具 | `tools/FilesystemTools.java` | list_dir / read_file / write_file / edit_file（多级模糊匹配） |
| 会话物理隔离 | `session/SessionManager.java` | 每会话一个目录，session.json + messages.jsonl |
| 成本追踪 | `cost/CostTracker.java` | 按模型单价表；agnes 单价待填（占位注释在） |
| 链路追踪 | `tracer/Tracer.java` | JSONL Span（LLM_CALL/TOOL_CALL/THOUGHT/ACTION/…） |
| 子智能体（隔离上下文+工具裁剪+超时） | `subagent/Subagent.java` | 委派任务、状态机（CREATED→…→TIMEOUT） |
| 多智能体编排（规划→并发执行→汇总） | `multiagent/MultiAgent.java` | Orchestrator 拆任务 → 线程池并发 Worker → 汇总摘要 |
| 中间件拦截 | `middleware/MiddlewareChain.java` + `ShellGuardMiddleware.java` | 六阶段拦截上下文；危险命令拦截已实现，审批流待补 |
| 记忆（文件持久化） | `memory/MemoryManager.java` | WORKING/EPISODIC/SEMANTIC/PROCEDURAL/TODO 五类 |
| Prompt 模块化组装 | `prompt/PromptBuilder.java` | AGENTS.md / IDENTITY.md / skills 片段按优先级拼装 |
| 流式进度事件 | `web/ChatController.java`（SSE） | turn_start / tool_call / tool_result / token_delta / token_update / compaction / checkpoint / done |

### ✅ 已对齐（补齐后新增/接线项）

| WorkBuddy 能力 | harness-java 对应物 | 备注 |
|---|---|---|
| Shell/命令执行工具 | `tools/ShellTool.java`（`run_command`） | workspace 解析 + cwd 越界拒绝 + 300s 超时强杀 + 8000 字符截断；CLI/Web 均注册 |
| 危险命令拦截 | `middleware/ShellGuardMiddleware.java` | rm -rf / ~ /*、mkfs、dd、del /s|/q、format、git push --force、shutdown、reg delete、fork 炸弹、/dev/sd 整块写；拦截后错误信息回传 LLM |
| 上下文压缩自动接线 | `MainLoop.applyCompaction()`（Think 前） | CLI/Web 均接入；超阈值阶梯降级 + 远端摘要 |
| 循环内检查点 | `SessionManager.saveCheckpoint/loadCheckpoint` + CLI `--resume` | 每轮落盘 checkpoint.json；纯续跑 `loop.run(null)` 不追加 user 消息 |
| token 级流式 | `BaseProvider.completeStream()` + `OpenAiCompatProvider`/`ClaudeProvider` SSE 实现 | 主循环 `think()` 优先流式，边收边发 `token_delta`；不支持的 Provider 回落 `complete()` |
| 子任务结果摘要化 | `subagent/Subagent.java` | >600 字符结果用 provider 压成 ≤300 字符摘要回传，附 `[子任务全量结果 N 字符已压缩...]` 标记 |

### ⚠️ 部分对齐（有骨架，缺接线或深度）

| 能力 | 差距 |
|---|---|
| 交互审批 | `Middleware` 链就绪，但无审批模板与等待机制（Python 版 `integrations/approval_templates.py` 亦未平移） |
| 结构化任务板 | 只有 `MemoryManager` TODO；无 TaskCreate/TaskUpdate 式看板与依赖关系 |
| Windows 超时强杀的孤儿孙进程 | `destroyForcibly` 只杀直接子进程（cmd.exe）；被强杀命令派生的外部程序（如 `ping`）会短暂存活并占住 cwd。JDK 8 无 `Process.pid()`，整树强杀需外部协助，属已知限制 |

### ❌ 未对齐（差距项，均不阻塞长任务稳定性）

| 能力 | 影响 | 补齐成本 |
|---|---|---|
| **MCP / 外部工具服务器** | 无法接外部工具生态 | 按需，不阻塞长任务稳定性 |
| **浏览器自动化** | 网页类任务缺失 | 工具层可插拔，不阻塞 |
| **Skills/Hooks 体系** | `PromptBuilder` 只加载 skills/*.md 片段；无运行时 hook | 按需 |

## 三、补齐路线（2026-11-30 全部完成 ✅）

1. ~~**ShellTool**~~ ✅ `tools/ShellTool.java`：`run_command` + workspace 解析 + 300s 超时 + 8000 字符截断 + `ShellGuardMiddleware` 危险命令拦截。
2. ~~**压缩接入主循环**~~ ✅ `MainLoop.applyCompaction()`：每轮 Think 前按用量比阶梯降级（CLI/Web 双入口已接）。
3. ~~**循环内检查点**~~ ✅ 每轮结束 `saveCheckpoint(messages)` 落盘；CLI `--resume <session-id>` 恢复续跑。
4. ~~**LLM 流式**~~ ✅ `completeStream()` SSE 实现（OpenAI 兼容 + Claude），主循环发 `token_delta`，`ChatController` 转发到 SSE。
5. ~~**子任务结果压缩**~~ ✅ `Subagent` 结果 >600 字符时摘要化回传（≤300 字符）。

1–5 全部完成，长任务稳定性对标 WorkBuddy 的 CLI/服务形态；测试 22 例全绿（`mvn test`）。

## 四、为什么「骨架 70%」的判断成立

- 稳定性四层防线里，熔断（3）与死循环检测（4）已完整；压缩（1）与断点（2）是「类写好了没接线」——属于工程量小、位置明确的收尾，不是架构返工。
- 工具层差距（shell/浏览器/MCP）全部落在 `ToolRegistry` 的扩展点上，不需要动主循环——这正是当初模块化设计的回报。
- 唯一需要留意的隐性差距：Java 版主循环是同步的（Python 版 asyncio），单轮内工具并发靠线程池。长任务里若有大量 IO 密集工具，吞吐不如事件循环，但稳定性不受影响。
