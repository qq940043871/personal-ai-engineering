package com.openclaw.harness.middleware;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** ShellGuardMiddleware：危险命令模式匹配。 */
class ShellGuardMiddlewareTest {

    private final ShellGuardMiddleware guard = new ShellGuardMiddleware();

    @Test
    void detectsDangerousPatterns() {
        assertTrue(ShellGuardMiddleware.isDangerous("rm -rf /"));
        assertTrue(ShellGuardMiddleware.isDangerous("rm -rf ~"));
        assertTrue(ShellGuardMiddleware.isDangerous("sudo rm -rf /"));
        assertTrue(ShellGuardMiddleware.isDangerous("git push origin main --force"));
        assertTrue(ShellGuardMiddleware.isDangerous("del /s /q C:\\data"));
        assertTrue(ShellGuardMiddleware.isDangerous("format C:"));
        assertTrue(ShellGuardMiddleware.isDangerous("mkfs.ext4 /dev/sda1"));
        assertTrue(ShellGuardMiddleware.isDangerous("shutdown -s"));
    }

    @Test
    void allowsSafeCommands() {
        assertFalse(ShellGuardMiddleware.isDangerous("mvn test"));
        assertFalse(ShellGuardMiddleware.isDangerous("git status"));
        assertFalse(ShellGuardMiddleware.isDangerous("ls -la"));
        assertFalse(ShellGuardMiddleware.isDangerous(null));
    }

    @Test
    void interceptPhaseAndTool() {
        InterceptResult result = guard.intercept(new InterceptContext(InterceptContext.Phase.PRE_TOOL_CALL));
        // 非 run_command 工具放行
        assertTrue(result.isAllowed());

        InterceptContext ctx = new InterceptContext(InterceptContext.Phase.PRE_TOOL_CALL);
        ctx.setToolName("run_command");
        Map<String, Object> args = new HashMap<>();
        args.put("command", "rm -rf /");
        ctx.setToolArgs(args);
        InterceptResult denied = guard.intercept(ctx);
        assertFalse(denied.isAllowed());
        assertTrue(denied.getReason().contains("危险命令"));
    }
}
