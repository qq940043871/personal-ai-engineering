package com.openclaw.harness.middleware;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Shell 危险命令拦截中间件（WorkBuddy 对标第 1 项的安全半边）。
 *
 * <p>在 {@code PRE_TOOL_CALL} 阶段检查 {@code run_command} 的命令串，
 * 命中危险模式时返回 {@code allowed=false}——主循环把错误信息作为工具结果回给 LLM，
 * 命令不会执行。</p>
 *
 * <p>当前为「拦截并说明」模式；人工审批流（requiresApproval + 等待机制）待接入。</p>
 */
public class ShellGuardMiddleware implements Middleware {

    /** 危险命令模式（大小写不敏感）。 */
    private static final List<Pattern> DANGEROUS = new ArrayList<>();

    static {
        // 文件系统毁灭
        DANGEROUS.add(Pattern.compile("rm\\s+(-[a-zA-Z]*r[a-zA-Z]*f[a-zA-Z]*\\s+)?(/\\s*(\\s|$)|~|/\\*)", Pattern.CASE_INSENSITIVE));
        DANGEROUS.add(Pattern.compile("mkfs\\.", Pattern.CASE_INSENSITIVE));
        DANGEROUS.add(Pattern.compile("dd\\s+if=.*of=/dev/", Pattern.CASE_INSENSITIVE));
        // Windows 毁灭（del /s、del /q、del /a 及其组合，标志间可有空格）
        DANGEROUS.add(Pattern.compile("del\\s+(?:/[a-z]\\s*)+[a-z]:\\\\", Pattern.CASE_INSENSITIVE));
        DANGEROUS.add(Pattern.compile("format\\s+[a-z]:", Pattern.CASE_INSENSITIVE));
        // git 强推
        DANGEROUS.add(Pattern.compile("git\\s+push\\s+.*--force(\\w*)|git\\s+push\\s+.*\\s-f\\b", Pattern.CASE_INSENSITIVE));
        // 系统/注册表
        DANGEROUS.add(Pattern.compile("shutdown\\s+(-[sr]\\w*)?", Pattern.CASE_INSENSITIVE));
        DANGEROUS.add(Pattern.compile("reg\\s+delete\\s+", Pattern.CASE_INSENSITIVE));
        // fork 炸弹
        DANGEROUS.add(Pattern.compile(":\\s*\\{\\s*:\\|:\\s*&\\s*\\}\\s*:", Pattern.CASE_INSENSITIVE));
        // 磁盘整块写
        DANGEROUS.add(Pattern.compile(">\\s*/dev/(sd|nvme|xvd)d", Pattern.CASE_INSENSITIVE));
    }

    @Override
    public InterceptResult intercept(InterceptContext context) {
        if (context.getPhase() != InterceptContext.Phase.PRE_TOOL_CALL) {
            return InterceptResult.allowed();
        }
        if (!"run_command".equals(context.getToolName())) {
            return InterceptResult.allowed();
        }
        Object command = context.getToolArgs() == null ? null : context.getToolArgs().get("command");
        if (command == null) {
            return InterceptResult.allowed();
        }
        String cmd = String.valueOf(command);
        for (Pattern pattern : DANGEROUS) {
            if (pattern.matcher(cmd).find()) {
                return InterceptResult.denied("危险命令被安全策略拦截: " + cmd
                        + "。如需执行请人工确认后改写命令（如加限定路径）。");
            }
        }
        return InterceptResult.allowed();
    }

    /** 便捷方法：直接检查命令串。 */
    public static boolean isDangerous(String command) {
        if (command == null) {
            return false;
        }
        for (Pattern pattern : DANGEROUS) {
            if (pattern.matcher(command).find()) {
                return true;
            }
        }
        return false;
    }
}
