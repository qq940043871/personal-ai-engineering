package com.openclaw.harness.tools;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** ShellTool：命令执行、workspace 越界拒绝、超时。 */
class ShellToolTest {

    @TempDir
    Path tempDir;

    private ToolRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new ToolRegistry();
        ShellTool.registerAll(registry, tempDir.toString(), 10);
    }

    @Test
    void runsCommandAndReturnsOutput() {
        Map<String, Object> args = new HashMap<>();
        args.put("command", "echo hello-harness");
        String result = registry.dispatch("run_command", args);
        assertTrue(result.contains("hello-harness"), result);
        assertTrue(result.contains("退出码: 0"), result);
    }

    @Test
    void rejectsCwdEscape() {
        Map<String, Object> args = new HashMap<>();
        args.put("command", "cd");
        args.put("cwd", "../escape");
        String result = registry.dispatch("run_command", args);
        assertTrue(result.contains("越界"), result);
    }

    @Test
    void timeoutKillsProcess() throws Exception {
        // 独立 workspace：强杀后孤儿孙进程（ping）会占住该目录作 CWD，
        // 不能放在 JUnit @TempDir 树内（删除失败会触发 TempDirectory 无限重试递归）
        Path ws = Files.createTempDirectory("shelltool-ws");
        ToolRegistry localRegistry = new ToolRegistry();
        ShellTool.registerAll(localRegistry, ws.toString(), 10);
        Map<String, Object> args = new HashMap<>();
        // ping 是外部命令：cmd.exe 被强杀后孙进程会短暂存活（已知限制，见 WORKBUDDY_PARITY.md）
        args.put("command", "ping 127.0.0.1 -n 30");
        args.put("timeout_seconds", 2);
        long start = System.currentTimeMillis();
        String result = localRegistry.dispatch("run_command", args);
        long elapsed = System.currentTimeMillis() - start;
        assertTrue(result.contains("超时"), result);
        assertTrue(elapsed < 20_000, "超时强杀应快速返回，实际耗时 " + elapsed + "ms");
    }
}
