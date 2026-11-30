package com.openclaw.harness.reminder;

import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

/**
 * System Reminders（Python 版 harness/system_reminders.py 的核心子集）。
 *
 * <p>行为干预与防死循环：检测重复执行模式，超出阈值时返回干预提示（注入 system 消息）。</p>
 */
public class SystemReminders {

    /** 循环类型 */
    public enum LoopType {
        REPETITION,      // 重复执行
        OSCILLATION,    // 振荡（来回切换）
        STUCK,           // 卡住
        NO_PROGRESS,     // 无进展
        INFINITE_TOOL    // 无限调用工具
    }

    /** 触发干预前允许的最大重复次数 */
    private static final int REPETITION_THRESHOLD = 3;
    /** 记录窗口 */
    private static final int WINDOW_SIZE = 20;

    private final Deque<String> recentActions = new LinkedList<>();

    /**
     * 记录一次工具调用动作，返回检测到的循环类型（null = 正常）。
     *
     * @param toolName 工具名
     * @param args     参数（用于识别完全重复）
     */
    public LoopType recordAction(String toolName, Map<String, Object> args) {
        String signature = toolName + ":" + (args == null ? "" : args.toString());
        recentActions.addLast(signature);
        while (recentActions.size() > WINDOW_SIZE) {
            recentActions.removeFirst();
        }

        // 统计窗口内完全相同的签名出现次数
        int repeats = 0;
        for (Iterator<String> it = recentActions.descendingIterator(); it.hasNext(); ) {
            if (it.next().equals(signature)) {
                repeats++;
            } else {
                break;
            }
        }
        if (repeats >= REPETITION_THRESHOLD) {
            return LoopType.REPETITION;
        }

        // 振荡检测：同一对动作来回切换（A,B,A,B）
        if (recentActions.size() >= 4) {
            String[] window = recentActions.toArray(new String[0]);
            int n = window.length;
            String a = window[n - 1];
            String b = window[n - 2];
            String c = window[n - 3];
            String d = window[n - 4];
            if (a.equals(c) && b.equals(d) && !a.equals(b)) {
                return LoopType.OSCILLATION;
            }
        }
        return null;
    }

    /** 生成干预提示（检测到循环时）。 */
    public String buildReminder(LoopType type) {
        switch (type) {
            case REPETITION:
                return "[系统提醒] 检测到重复执行相同工具调用。请更换策略或直接向用户报告进展，避免死循环。";
            case OSCILLATION:
                return "[系统提醒] 检测到在两个操作之间来回切换。请选择一个方向继续推进。";
            case STUCK:
                return "[系统提醒] 检测到你已卡住。请重新分析问题，必要时向用户求助。";
            case NO_PROGRESS:
                return "[系统提醒] 最近几轮没有实质进展。请调整方法。";
            case INFINITE_TOOL:
                return "[系统提醒] 工具调用次数过多。请收敛并给出阶段性结论。";
            default:
                return "";
        }
    }

    /** 便捷方法：记录并返回需要注入的提醒（空字符串 = 无需干预）。 */
    public String recordAndRemind(String toolName, Map<String, Object> args) {
        LoopType type = recordAction(toolName, args);
        return type == null ? "" : buildReminder(type);
    }

    /** 清空记录（新任务开始时调用）。 */
    public void reset() {
        recentActions.clear();
    }

    /** 当前窗口快照（调试用）。 */
    public List<String> snapshot() {
        return new ArrayList<>(recentActions);
    }
}
