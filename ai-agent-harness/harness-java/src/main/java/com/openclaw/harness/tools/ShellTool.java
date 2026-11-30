package com.openclaw.harness.tools;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Shell 工具集（补齐 WorkBuddy 对标的第 1 项）：在工作区内执行命令并返回输出。
 *
 * <p>安全口径：</p>
 * <ul>
 *   <li>cwd 默认 workspace，所有相对路径解析到 workspace 内（越界拒绝）</li>
 *   <li>默认超时 300s，超时强杀进程</li>
 *   <li>输出超 8000 字符截断（可参数化）</li>
 *   <li>危险命令由 {@code ShellGuardMiddleware} 在 PRE_TOOL_CALL 阶段拦截</li>
 * </ul>
 */
public final class ShellTool {

    private ShellTool() {
    }

    public static void registerAll(ToolRegistry registry, String workspace, int defaultTimeoutSeconds) {
        final Path base = Paths.get(workspace == null || workspace.isEmpty() ? "." : workspace).toAbsolutePath();

        registry.register("run_command",
                "在工作区内执行 shell 命令并返回输出（退出码 + stdout/stderr）。用于构建、测试、git、包管理等操作。",
                concat(
                        params("command", "string", "要执行的命令", true),
                        params("cwd", "string", "工作目录，默认 workspace 根", false),
                        params("timeout_seconds", "integer", "超时秒数，默认 " + defaultTimeoutSeconds, false),
                        params("max_output_chars", "integer", "输出最大字符数，默认 8000", false)),
                args -> {
                    String command = argStr(args, "command");
                    if (command == null || command.trim().isEmpty()) {
                        return "错误：command 不能为空";
                    }
                    Path cwd = base.resolve(argStr(args, "cwd", ".")).normalize();
                    if (!cwd.startsWith(base)) {
                        return "错误：cwd 越界（必须在 workspace " + base + " 内）";
                    }
                    int timeout = Math.max(1, argInt(args, "timeout_seconds", defaultTimeoutSeconds));
                    int maxOut = Math.max(256, argInt(args, "max_output_chars", 8000));

                    ProcessBuilder pb = new ProcessBuilder(shellFor(command));
                    pb.directory(cwd.toFile());
                    pb.redirectErrorStream(true); // 合并 stderr，避免管道死锁

                    Process process = null;
                    try {
                        process = pb.start();
                        final Process p = process; // lambda 需 effectively final 引用
                        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                        Thread reader = new Thread(() -> {
                            try {
                                copy(p.getInputStream(), buffer);
                            } catch (Exception ignored) {
                                // 进程被销毁时中断读线程属正常
                            }
                        });
                        reader.setDaemon(true);
                        reader.start();

                        boolean finished = process.waitFor(timeout, TimeUnit.SECONDS);
                        reader.join(2000);
                        String output = new String(buffer.toByteArray(), StandardCharsets.UTF_8);

                        StringBuilder result = new StringBuilder();
                        if (!finished) {
                            process.destroyForcibly();
                            result.append("错误：命令超时（").append(timeout).append("s），已强杀进程。\n");
                            result.append("已产出的输出：\n");
                            result.append(truncate(output, maxOut, 0));
                            return result.toString();
                        }
                        int exit = process.exitValue();
                        result.append("退出码: ").append(exit).append('\n');
                        result.append("工作目录: ").append(cwd).append('\n');
                        result.append("--- 输出 ---\n");
                        result.append(truncate(output, maxOut, output.length()));
                        return result.toString();
                    } catch (Exception e) {
                        return "错误：启动命令失败: " + e.getMessage();
                    } finally {
                        if (process != null && process.isAlive()) {
                            process.destroyForcibly();
                        }
                    }
                },
                "shell", null);
    }

    /** Windows 走 cmd /c，其余走 sh -c。 */
    private static List<String> shellFor(String command) {
        if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
            List<String> cmd = new ArrayList<>();
            cmd.add("cmd.exe");
            cmd.add("/c");
            cmd.add(command);
            return cmd;
        }
        List<String> cmd = new ArrayList<>();
        cmd.add("sh");
        cmd.add("-c");
        cmd.add(command);
        return cmd;
    }

    private static void copy(InputStream in, ByteArrayOutputStream out) throws Exception {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
    }

    private static String truncate(String s, int max, int originalLength) {
        if (s.length() <= max) {
            return s;
        }
        return s.substring(0, max) + "\n...[输出截断：共 " + originalLength + " 字符，保留前 " + max + "]";
    }

    // ── 参数 Schema / 读取辅助（与 FilesystemTools 同口径） ───────────

    private static Map<String, Object> params(String name, String type, String description, boolean required) {
        Map<String, Object> prop = new LinkedHashMap<>();
        prop.put("type", type);
        prop.put("description", description);
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new HashMap<>();
        properties.put(name, prop);
        schema.put("properties", properties);
        if (required) {
            schema.put("required", java.util.Collections.singletonList(name));
        }
        return schema;
    }

    private static Map<String, Object> concat(Map<String, Object> first, Map<String, Object> second,
                                              Map<String, Object>... rest) {
        Map<String, Object> merged = new LinkedHashMap<>();
        Map<String, Object> properties = new LinkedHashMap<>();
        mergeProperties(properties, first);
        mergeProperties(properties, second);
        for (Map<String, Object> item : rest) {
            mergeProperties(properties, item);
        }
        merged.put("type", "object");
        merged.put("properties", properties);
        List<String> required = new ArrayList<>();
        collectRequired(first, required);
        collectRequired(second, required);
        for (Map<String, Object> item : rest) {
            collectRequired(item, required);
        }
        if (!required.isEmpty()) {
            merged.put("required", required);
        }
        return merged;
    }

    @SuppressWarnings("unchecked")
    private static void mergeProperties(Map<String, Object> target, Map<String, Object> schema) {
        Object props = schema.get("properties");
        if (props instanceof Map) {
            target.putAll((Map<String, Object>) props);
        }
    }

    @SuppressWarnings("unchecked")
    private static void collectRequired(Map<String, Object> schema, List<String> required) {
        Object r = schema.get("required");
        if (r instanceof List) {
            required.addAll((List<String>) r);
        }
    }

    private static String argStr(Map<String, Object> args, String key) {
        return argStr(args, key, null);
    }

    private static String argStr(Map<String, Object> args, String key, String fallback) {
        Object v = args.get(key);
        return v == null ? fallback : String.valueOf(v);
    }

    private static int argInt(Map<String, Object> args, String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        if (v == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(String.valueOf(v));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
