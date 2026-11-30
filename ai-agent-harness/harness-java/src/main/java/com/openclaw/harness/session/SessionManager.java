package com.openclaw.harness.session;
import com.openclaw.harness.util.Log;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Session 管理器（Python 版 harness/session/manager.py）。
 *
 * <p>物理隔离：每个 Session 一个目录，含 session.json（元数据）+ messages.jsonl（消息历史）。</p>
 */
public class SessionManager {

    private final Path baseDir;

    public SessionManager(Path baseDir) {
        this.baseDir = baseDir;
        try {
            Files.createDirectories(baseDir);
        } catch (IOException e) {
            throw new IllegalStateException("无法创建 session 目录: " + baseDir, e);
        }
    }

    public SessionManager(String baseDir) {
        this(Paths.get(baseDir));
    }

    /** 创建新 Session（ID = 时间戳_slug）。 */
    public Session create(String taskDescription) {
        // LocalDateTime 而非 Instant：DateTimeFormatter 无时区时格式化 Instant
        // 在 JDK 8 会抛 UnsupportedTemporalTypeException
        String timestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss")
                .format(java.time.LocalDateTime.now());
        String slug = makeSlug(taskDescription);
        String sessionId = slug.isEmpty() ? timestamp : timestamp + "_" + slug;
        Session session = new Session(baseDir.resolve(sessionId));
        SessionMeta meta = new SessionMeta(sessionId, System.currentTimeMillis() / 1000.0,
                taskDescription == null ? "" : taskDescription);
        session.setMeta(meta);
        session.saveMeta();
        return session;
    }

    /** 按 ID 加载已有 Session。 */
    public Session load(String sessionId) {
        return Session.load(baseDir.resolve(sessionId));
    }

    /** 列出所有 Session（按创建时间倒序）。 */
    public List<SessionMeta> listSessions() {
        List<SessionMeta> result = new ArrayList<>();
        if (!Files.isDirectory(baseDir)) {
            return result;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(baseDir)) {
            List<Path> dirs = new ArrayList<>();
            for (Path entry : stream) {
                if (Files.isDirectory(entry)) {
                    dirs.add(entry);
                }
            }
            dirs.sort((a, b) -> Long.compare(mtime(b), mtime(a)));
            for (Path dir : dirs) {
                SessionMeta meta = Session.loadMeta(dir);
                if (meta != null) {
                    result.add(meta);
                }
            }
        } catch (IOException e) {
            Log.warn( "列举 session 失败: {0}", e.toString());
        }
        return result;
    }

    private static long mtime(Path dir) {
        try {
            return Files.getLastModifiedTime(dir).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }

    /** 从文本生成 URL 友好的 slug（取前 3 个词）。 */
    static String makeSlug(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String[] words = text.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(3, words.length); i++) {
            if (i > 0) {
                sb.append('-');
            }
            sb.append(words[i].replaceAll("[^a-zA-Z0-9_-]+", ""));
        }
        return sb.toString();
    }

    /** 单个会话的完整上下文（messages.jsonl 追加写）。 */
    public static class Session {

        private final Path dir;
        private final Path metaPath;
        private final Path messagesPath;
        private SessionMeta meta;

        Session(Path dir) {
            this.dir = dir;
            this.metaPath = dir.resolve("session.json");
            this.messagesPath = dir.resolve("messages.jsonl");
        }

        static Session load(Path dir) {
            Session session = new Session(dir);
            session.meta = loadMeta(dir);
            return session;
        }

        static SessionMeta loadMeta(Path dir) {
            Path metaPath = dir.resolve("session.json");
            if (!Files.isRegularFile(metaPath)) {
                return null;
            }
            try {
                String json = new String(Files.readAllBytes(metaPath), StandardCharsets.UTF_8);
                Map<String, Object> data = com.openclaw.harness.util.Json.mapper()
                        .readValue(json, Map.class);
                SessionMeta meta = new SessionMeta();
                meta.setSessionId(String.valueOf(data.getOrDefault("session_id", dir.getFileName())));
                meta.setCreatedAt(asDouble(data.get("created_at")));
                meta.setTaskDescription(String.valueOf(data.getOrDefault("task_description", "")));
                meta.setStatus(String.valueOf(data.getOrDefault("status", "active")));
                meta.setTurns(asInt(data.get("turns")));
                meta.setTotalTokens(asLong(data.get("total_tokens")));
                meta.setErrorCount(asInt(data.get("error_count")));
                return meta;
            } catch (IOException e) {
                return null;
            }
        }

        public void setMeta(SessionMeta meta) {
            this.meta = meta;
        }

        public SessionMeta getMeta() {
            return meta;
        }

        /** 保存元数据。 */
        public void saveMeta() {
            try {
                if (dir.getParent() != null) {
                    Files.createDirectories(dir);
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("session_id", meta.getSessionId());
                data.put("created_at", meta.getCreatedAt());
                data.put("task_description", meta.getTaskDescription());
                data.put("status", meta.getStatus());
                data.put("turns", meta.getTurns());
                data.put("total_tokens", meta.getTotalTokens());
                data.put("error_count", meta.getErrorCount());
                Files.write(metaPath,
                        com.openclaw.harness.util.Json.stringify(data).getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                Log.warn( "保存 session 元数据失败: {0}", e.toString());
            }
        }

        /** 追加消息（JSONL）。 */
        public void appendMessage(Map<String, Object> message) {
            try {
                if (dir.getParent() != null) {
                    Files.createDirectories(dir);
                }
                Files.write(messagesPath,
                        (com.openclaw.harness.util.Json.stringify(message) + "\n").getBytes(StandardCharsets.UTF_8),
                        java.nio.file.StandardOpenOption.CREATE,
                        java.nio.file.StandardOpenOption.APPEND);
            } catch (IOException e) {
                Log.warn( "追加消息失败: {0}", e.toString());
            }
        }

        /**
         * 循环内检查点：整段 messages 落盘（每轮调用覆盖写）。
         * 崩溃后 {@link #loadCheckpoint()} 恢复，续跑不再重做已完成的工作。
         */
        public void saveCheckpoint(List<Map<String, Object>> messages) {
            Path file = dir.resolve("checkpoint.json");
            try {
                if (dir.getParent() != null) {
                    Files.createDirectories(dir);
                }
                Files.write(file, com.openclaw.harness.util.Json.stringify(messages).getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                Log.warn("保存检查点失败: {0}", e.toString());
            }
        }

        /** 读取检查点；不存在返回 null。 */
        @SuppressWarnings("unchecked")
        public List<Map<String, Object>> loadCheckpoint() {
            Path file = dir.resolve("checkpoint.json");
            if (!Files.isRegularFile(file)) {
                return null;
            }
            try {
                String json = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                List<Map<String, Object>> result =
                        com.openclaw.harness.util.Json.mapper().readValue(json, List.class);
                return result == null ? new ArrayList<>() : result;
            } catch (IOException e) {
                Log.warn("读取检查点失败: {0}", e.toString());
                return null;
            }
        }

        /** 读取全部消息。 */
        public List<Map<String, Object>> messages() {
            List<Map<String, Object>> result = new ArrayList<>();
            if (!Files.isRegularFile(messagesPath)) {
                return result;
            }
            try (Stream<String> lines = Files.lines(messagesPath, StandardCharsets.UTF_8)) {
                lines.filter(l -> !l.trim().isEmpty())
                        .forEach(line -> {
                            try {
                                @SuppressWarnings("unchecked")
                                Map<String, Object> msg = com.openclaw.harness.util.Json.mapper()
                                        .readValue(line, Map.class);
                                result.add(msg);
                            } catch (IOException ignored) {
                                // 跳过坏行
                            }
                        });
            } catch (IOException e) {
                Log.warn( "读取消息失败: {0}", e.toString());
            }
            return result;
        }

        public Path getDir() {
            return dir;
        }
    }

    /** Session 元数据。 */
    public static class SessionMeta {

        private String sessionId;
        private double createdAt;
        private String taskDescription = "";
        private String status = "active";
        private int turns;
        private long totalTokens;
        private int errorCount;

        SessionMeta() {
        }

        public SessionMeta(String sessionId, double createdAt, String taskDescription) {
            this.sessionId = sessionId;
            this.createdAt = createdAt;
            this.taskDescription = taskDescription;
        }

        public String getSessionId() {
            return sessionId;
        }

        public void setSessionId(String sessionId) {
            this.sessionId = sessionId;
        }

        public double getCreatedAt() {
            return createdAt;
        }

        public void setCreatedAt(double createdAt) {
            this.createdAt = createdAt;
        }

        public String getTaskDescription() {
            return taskDescription;
        }

        public void setTaskDescription(String taskDescription) {
            this.taskDescription = taskDescription;
        }

        public String getStatus() {
            return status;
        }

        public void setStatus(String status) {
            this.status = status;
        }

        public int getTurns() {
            return turns;
        }

        public void setTurns(int turns) {
            this.turns = turns;
        }

        public long getTotalTokens() {
            return totalTokens;
        }

        public void setTotalTokens(long totalTokens) {
            this.totalTokens = totalTokens;
        }

        public int getErrorCount() {
            return errorCount;
        }

        public void setErrorCount(int errorCount) {
            this.errorCount = errorCount;
        }
    }

    private static int asInt(Object o) {
        return o instanceof Number ? ((Number) o).intValue() : 0;
    }

    private static long asLong(Object o) {
        return o instanceof Number ? ((Number) o).longValue() : 0L;
    }

    private static double asDouble(Object o) {
        return o instanceof Number ? ((Number) o).doubleValue() : System.currentTimeMillis() / 1000.0;
    }
}
