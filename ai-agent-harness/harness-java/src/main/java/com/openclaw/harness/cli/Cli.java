package com.openclaw.harness.cli;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Scanner;

import com.openclaw.harness.compactor.ContextCompactor;
import com.openclaw.harness.cost.CostTracker;
import com.openclaw.harness.loop.LoopResult;
import com.openclaw.harness.loop.MainLoop;
import com.openclaw.harness.middleware.MiddlewareChain;
import com.openclaw.harness.middleware.ShellGuardMiddleware;
import com.openclaw.harness.prompt.PromptBuilder;
import com.openclaw.harness.provider.BaseProvider;
import com.openclaw.harness.provider.ProviderFactory;
import com.openclaw.harness.session.SessionManager;
import com.openclaw.harness.tools.FilesystemTools;
import com.openclaw.harness.tools.ShellTool;
import com.openclaw.harness.tools.ToolRegistry;
import com.openclaw.harness.tracer.Tracer;

/**
 * CLI 入口（Python 版 main.py 的 Java 对应物）。
 *
 * <pre>
 *   java -jar harness-java.jar "帮我分析当前目录的项目结构"   # 单次任务
 *   java -jar harness-java.jar                              # 交互模式
 *   java -jar harness-java.jar --config config/config.yaml "任务"
 *   java -jar harness-java.jar --provider doubao "任务"
 * </pre>
 */
public final class Cli {

    public static void main(String[] args) {
        CmdOptions options = CmdOptions.parse(args);

        BaseProvider provider;
        if (options.configFile != null) {
            try {
                provider = ProviderFactory.loadFromYaml(
                        Paths.get(options.configFile).toAbsolutePath().toString(), options.provider);
            } catch (Exception e) {
                System.err.println("加载配置失败: " + e.getMessage());
                System.exit(1);
                return;
            }
        } else {
            // 无配置文件：从环境变量取 key（与 Python 版快捷函数口径一致）
            String providerType = options.provider == null ? "agnes" : options.provider;
            String envVar = envVarFor(providerType);
            String apiKey = System.getenv(envVar);
            if (apiKey == null || apiKey.isEmpty()) {
                System.err.println("未指定 --config，且环境变量 " + envVar + " 未设置");
                System.exit(1);
                return;
            }
            java.util.Map<String, Object> kwargs = new java.util.HashMap<>();
            kwargs.put("api_key", apiKey);
            kwargs.put("model", "agnes-3.0-flash");
            kwargs.put("base_url", "https://apihub.agnes-ai.com/v1");
            provider = ProviderFactory.createProvider(providerType, kwargs);
        }

        ToolRegistry tools = new ToolRegistry();
        FilesystemTools.registerAll(tools, options.workspace);
        ShellTool.registerAll(tools, options.workspace, 300);

        PromptBuilder promptBuilder = new PromptBuilder(options.workspace)
                .loadAgentsMd()
                .loadIdentity();

        CostTracker costTracker = new CostTracker();
        Tracer tracer = Tracer.createDefault();

        // 长任务三件套：自动压缩 + ShellGuard 中间件 + 循环内检查点
        ContextCompactor compactor = new ContextCompactor();
        MiddlewareChain middleware = new MiddlewareChain().add(new ShellGuardMiddleware());
        SessionManager sessionManager = new SessionManager(
                java.nio.file.Paths.get(options.workspace).resolve("sessions"));

        // --resume <session-id>：从检查点续跑（崩溃恢复）
        List<Map<String, Object>> resumeMessages = null;
        SessionManager.Session checkpointSession = null;
        if (options.resume != null) {
            SessionManager.Session session = sessionManager.load(options.resume);
            if (session == null || session.loadCheckpoint() == null) {
                System.err.println("检查点不存在: " + options.resume);
                System.exit(1);
                return;
            }
            resumeMessages = session.loadCheckpoint();
            checkpointSession = session;
            System.out.println("从检查点续跑: " + options.resume
                    + "（" + resumeMessages.size() + " 条历史消息）");
        } else {
            checkpointSession = sessionManager.create(options.message == null ? "cli" : options.message);
        }

        final List<Map<String, Object>> seed = resumeMessages;
        MainLoop loop = new MainLoop(provider, tools, promptBuilder.build(),
                50, 8192, null,
                turnResult -> System.out.println(
                        "  ↳ 第 " + turnResult.getTurn() + " 轮完成，工具结果 "
                                + turnResult.getToolResults().size() + " 条，耗时 "
                                + String.format("%.1fs", turnResult.getElapsed())),
                result -> System.out.println("  ↪ 循环结束: " + result.getStatus().value()),
                costTracker, tracer) {
            @Override
            protected List<Map<String, Object>> initMessages(String userMessage) {
                if (seed != null) {
                    return new ArrayList<>(seed); // 检查点续跑：不追加新 user 消息
                }
                return super.initMessages(userMessage);
            }
        };
        // 装配期注入（原地 mutate，保留匿名子类对 initMessages 的覆盖）
        loop.withCompaction(compactor)
                .withMiddleware(middleware)
                .withCheckpoint(checkpointSession, true);

        String message = options.message;
        if (options.resume != null && (message == null || message.isEmpty())) {
            message = null; // 纯续跑：不追加新 user 消息，直接接着上一轮
        }
        if (message != null) {
            runOnce(loop, message);
        } else if (options.resume != null) {
            LoopResult result = loop.run(null);
            System.out.println("状态: " + result.getStatus().value());
            System.out.println("结果: " + result.getContent());
        } else {
            interactive(loop);
        }

        System.out.println("\n成本报告: " + costTracker.report());
    }

    private static void runOnce(MainLoop loop, String message) {
        System.out.println("任务: " + message);
        System.out.println("----");
        LoopResult result = loop.run(message);
        System.out.println("----");
        System.out.println("状态: " + result.getStatus().value());
        System.out.println("结果: " + result.getContent());
        System.out.println("统计: " + result.getStats().toMap());
        if (result.getError() != null) {
            System.out.println("错误: " + result.getError());
        }
    }

    private static void interactive(MainLoop loop) {
        System.out.println("OpenClaw Agent Harness (Java) — 交互模式");
        System.out.println("输入任务开始；输入 /quit 退出，/stop 中止当前任务。");
        Scanner scanner = new Scanner(System.in);
        while (true) {
            System.out.print("> ");
            String line = scanner.nextLine().trim();
            if (line.isEmpty()) {
                continue;
            }
            if ("/quit".equals(line) || "/exit".equals(line)) {
                break;
            }
            if ("/stop".equals(line)) {
                loop.stop();
                continue;
            }
            runOnce(loop, line);
        }
    }

    /** Provider 名 → 环境变量名（与 Python 版 factory 快捷函数一致）。 */
    private static String envVarFor(String providerType) {
        switch (providerType) {
            case "agnes": return "AGNES_API_KEY";
            case "claude": return "ANTHROPIC_API_KEY";
            case "openai": return "OPENAI_API_KEY";
            case "doubao": return "DOUBAO_API_KEY";
            case "qwen": return "DASHSCOPE_API_KEY";
            case "deepseek": return "DEEPSEEK_API_KEY";
            case "spark": return "SPARK_API_KEY";
            case "volcengine_plan": return "VOLCANO_ENGINE_API_KEY";
            default: return providerType.toUpperCase().replace('_', '_') + "_API_KEY";
        }
    }

    /** CLI 参数。 */
    private static class CmdOptions {
        String message;
        String provider;
        String configFile;
        String workspace = ".";
        String resume;

        static CmdOptions parse(String[] args) {
            CmdOptions options = new CmdOptions();
            StringBuilder positional = new StringBuilder();
            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                switch (arg) {
                    case "--provider":
                    case "-p":
                        options.provider = next(args, ++i, arg);
                        break;
                    case "--config":
                    case "-c":
                        options.configFile = next(args, ++i, arg);
                        break;
                    case "--workspace":
                    case "-w":
                        options.workspace = next(args, ++i, arg);
                        break;
                    case "--resume":
                        options.resume = next(args, ++i, arg);
                        break;
                    default:
                        if (arg.startsWith("-")) {
                            System.err.println("未知参数: " + arg);
                            System.exit(1);
                        }
                        if (positional.length() > 0) {
                            positional.append(" ");
                        }
                        positional.append(arg);
                        break;
                }
            }
            options.message = positional.length() == 0 ? null : positional.toString();
            return options;
        }

        private static String next(String[] args, int i, String flag) {
            if (i >= args.length) {
                System.err.println("参数 " + flag + " 缺少取值");
                System.exit(1);
                return null;
            }
            return args[i];
        }
    }
}
