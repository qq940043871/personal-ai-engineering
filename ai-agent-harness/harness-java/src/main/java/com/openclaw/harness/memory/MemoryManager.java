package com.openclaw.harness.memory;
import com.openclaw.harness.util.Log;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Memory Manager（Python 版 harness/memory_manager.py 的核心子集）。
 *
 * <p>基于文件的持久化记忆：WORKING / EPISODIC / SEMANTIC / PROCEDURAL / TODO 五类，
 * 每个记忆文件一个 JSON（workspace/.memory/&lt;type&gt;/&lt;id&gt;.json）。</p>
 */
public class MemoryManager {

    public enum Type {
        WORKING, EPISODIC, SEMANTIC, PROCEDURAL, TODO
    }

    private final Path baseDir;

    public MemoryManager(Path baseDir) {
        this.baseDir = baseDir;
    }

    public MemoryManager(String workspace) {
        this(Paths.get(workspace == null || workspace.isEmpty() ? "." : workspace)
                .resolve(".memory"));
    }

    /** 写入一条记忆，返回记忆 ID。 */
    public String remember(Type type, String key, String content, Map<String, Object> extra) {
        try {
            Path dir = baseDir.resolve(type.name().toLowerCase());
            Files.createDirectories(dir);
            String id = key == null || key.isEmpty()
                    ? Instant.now().toString().replaceAll("[^0-9]", "").substring(0, 14)
                    : key;
            Path file = dir.resolve(id + ".json");
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("id", id);
            data.put("type", type.name());
            data.put("key", key);
            data.put("content", content);
            data.put("created_at", Instant.now().toString());
            if (extra != null) {
                data.putAll(extra);
            }
            Files.write(file, com.openclaw.harness.util.Json.stringify(data).getBytes(StandardCharsets.UTF_8));
            return id;
        } catch (IOException e) {
            throw new IllegalStateException("写入记忆失败: " + e.getMessage(), e);
        }
    }

    /** 读取一条记忆。 */
    public Map<String, Object> recall(String id, Type type) {
        Path file = baseDir.resolve(type.name().toLowerCase()).resolve(id + ".json");
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> data = com.openclaw.harness.util.Json.mapper()
                    .readValue(new String(Files.readAllBytes(file), StandardCharsets.UTF_8), Map.class);
            return data;
        } catch (IOException e) {
            return null;
        }
    }

    /** 按类型列出全部记忆。 */
    public List<Map<String, Object>> list(Type type) {
        List<Map<String, Object>> result = new ArrayList<>();
        Path dir = baseDir.resolve(type.name().toLowerCase());
        if (!Files.isDirectory(dir)) {
            return result;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.json")) {
            List<Path> files = new ArrayList<>();
            for (Path entry : stream) {
                files.add(entry);
            }
            files.sort((a, b) -> a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString()));
            for (Path file : files) {
                Map<String, Object> data = recall(file.getFileName().toString().replace(".json", ""), type);
                if (data != null) {
                    result.add(data);
                }
            }
        } catch (IOException e) {
            Log.warn( "列举记忆失败: {0}", e.toString());
        }
        return result;
    }

    /** 追加一条待办。 */
    public String todo(String task, String status) {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("status", status == null ? "pending" : status);
        return remember(Type.TODO, task, task, extra);
    }

    /** 更新待办状态。 */
    public boolean setTodoStatus(String id, String status) {
        Map<String, Object> data = recall(id, Type.TODO);
        if (data == null) {
            return false;
        }
        data.put("status", status);
        try {
            Path file = baseDir.resolve("todo").resolve(id + ".json");
            Files.write(file, com.openclaw.harness.util.Json.stringify(data).getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** 清空某一类记忆。 */
    public void clear(Type type) {
        Path dir = baseDir.resolve(type.name().toLowerCase());
        try {
            if (Files.isDirectory(dir)) {
                Files.walk(dir)
                        .filter(p -> !p.equals(dir))
                        .forEach(p -> {
                            try {
                                Files.deleteIfExists(p);
                            } catch (IOException ignored) {
                                // best effort
                            }
                        });
            }
        } catch (IOException e) {
            Log.warn( "清空记忆失败: {0}", e.toString());
        }
    }
}
