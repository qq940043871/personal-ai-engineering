package com.openclaw.harness.tracer;
import com.openclaw.harness.util.Log;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tracer（Python 版 harness/tracer.py 的核心子集）。
 *
 * <p>记录执行链路 Span（LLM_CALL / TOOL_CALL / THOUGHT / ACTION / OBSERVATION / RESPONSE / ERROR），
 * 每条一行 JSONL，便于复盘与性能分析。</p>
 */
public class Tracer {

    public enum SpanType {
        LLM_CALL, TOOL_CALL, COMPACTION, THOUGHT, ACTION, OBSERVATION, RESPONSE, ERROR
    }

    public enum SpanStatus {
        OK, ERROR, TIMEOUT, CANCELLED
    }

    private final Path logFile;
    private final AtomicLong sequence = new AtomicLong(0);

    public Tracer(Path logFile) {
        this.logFile = logFile;
        try {
            if (logFile.getParent() != null) {
                Files.createDirectories(logFile.getParent());
            }
            Files.createFile(logFile);
        } catch (IOException e) {
            // 文件已存在则忽略
        }
    }

    public static Tracer createDefault() {
        return new Tracer(Paths.get("logs", "tracer.jsonl"));
    }

    /** 开始一个 Span（返回用于结束的 handle）。 */
    public Span begin(SpanType type, String name, Map<String, Object> metadata) {
        Span span = new Span(nextId(), type, name, metadata);
        return span;
    }

    /** 记录一个已完成的 Span（一行 JSONL）。 */
    public void record(Span span, SpanStatus status, String errorMessage) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("id", span.id);
        line.put("type", span.type.name());
        line.put("name", span.name);
        line.put("status", status.name());
        line.put("timestamp", Instant.now().toString());
        line.put("metadata", span.metadata);
        if (errorMessage != null) {
            line.put("error", errorMessage);
        }
        append(line);
    }

    public void record(SpanType type, String name, Map<String, Object> metadata) {
        record(new Span(nextId(), type, name, metadata), SpanStatus.OK, null);
    }

    private void append(Map<String, Object> line) {
        try {
            Files.write(logFile, (com.openclaw.harness.util.Json.stringify(line) + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            Log.warn( "Tracer 写入失败: {0}", e.toString());
        }
    }

    private String nextId() {
        return UUID.randomUUID().toString().substring(0, 8) + "-" + sequence.incrementAndGet();
    }

    /** 一个 Span 的句柄。 */
    public static class Span {
        private final String id;
        private final SpanType type;
        private final String name;
        private final Map<String, Object> metadata;

        Span(String id, SpanType type, String name, Map<String, Object> metadata) {
            this.id = id;
            this.type = type;
            this.name = name;
            this.metadata = metadata;
        }

        public String end(Tracer tracer, SpanStatus status, String errorMessage) {
            tracer.record(this, status, errorMessage);
            return id;
        }
    }
}
