package com.openclaw.harness.util;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * JDK 1.8 兼容的日志门面（System.Logger 是 JDK 9+ API，这里用 java.util.logging）。
 */
public final class Log {

    private Log() {
    }

    private static Logger logger(String name) {
        return Logger.getLogger(name);
    }

    public static void info(String msg, Object... args) {
        logger(Log.class.getName()).log(Level.INFO, msg, args);
    }

    public static void warn(String msg, Object... args) {
        logger(Log.class.getName()).log(Level.WARNING, msg, args);
    }

    public static void error(String msg, Object... args) {
        logger(Log.class.getName()).log(Level.SEVERE, msg, args);
    }

    /** 绑定调用方类名的日志器。 */
    public static Logger of(Class<?> clazz) {
        return Logger.getLogger(clazz.getName());
    }
}
