package com.openclaw.harness.web;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.openclaw.harness.cost.CostTracker;
import com.openclaw.harness.loop.LoopResult;
import com.openclaw.harness.loop.LoopStatus;
import com.openclaw.harness.loop.MainLoop;
import com.openclaw.harness.loop.StatefulMainLoop;
import com.openclaw.harness.provider.BaseProvider;
import com.openclaw.harness.session.SessionManager;
import com.openclaw.harness.tools.ToolRegistry;
import com.openclaw.harness.tracer.Tracer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Chat API（Python 版 web.py 的 REST + SSE 对应物）。
 *
 * <p>POST /api/chat         同步执行（一次返回最终结果）
 * POST /api/chat/stream   SSE 流式（turn_start / tool_call / tool_result / token_update / done）
 * GET  /api/session/{id}/restore  从会话历史恢复有状态循环</p>
 */
@RestController
@RequestMapping("/api")
public class ChatController {

    private final MainLoop mainLoop;
    private final StatefulMainLoop statefulMainLoop;
    private final BaseProvider provider;
    private final ToolRegistry tools;
    private final SessionManager sessionManager;
    private final CostTracker costTracker;
    private final Tracer tracer;
    private final ExecutorService eventsPool = Executors.newCachedThreadPool();

    @Autowired
    public ChatController(MainLoop mainLoop, StatefulMainLoop statefulMainLoop,
                          BaseProvider provider, ToolRegistry tools,
                          SessionManager sessionManager, CostTracker costTracker, Tracer tracer) {
        this.mainLoop = mainLoop;
        this.statefulMainLoop = statefulMainLoop;
        this.provider = provider;
        this.tools = tools;
        this.sessionManager = sessionManager;
        this.costTracker = costTracker;
        this.tracer = tracer;
    }

    /** 同步执行一次任务。 */
    @PostMapping(value = "/chat", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> chat(@RequestBody Map<String, Object> body) {
        String message = String.valueOf(body.getOrDefault("message", ""));
        String sessionId = String.valueOf(body.getOrDefault("session_id", ""));
        LoopResult result = run(message, sessionId, null);
        return toResponse(result);
    }

    /** SSE 流式执行。 */
    @PostMapping(value = "/chat/stream", produces = "text/event-stream")
    public SseEmitter chatStream(@RequestBody Map<String, Object> body) {
        SseEmitter emitter = new SseEmitter(600_000L);
        String message = String.valueOf(body.getOrDefault("message", ""));
        String sessionId = String.valueOf(body.getOrDefault("session_id", ""));

        eventsPool.execute(() -> {
            try {
                runStreaming(message, sessionId, emitter);
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }

    /** 从会话历史恢复有状态循环。 */
    @GetMapping("/session/{id}/restore")
    public ResponseEntity<Map<String, Object>> restore(@org.springframework.web.bind.annotation.PathVariable String id) {
        SessionManager.Session session = sessionManager.load(id);
        if (session == null || session.getMeta() == null) {
            return ResponseEntity.notFound().build();
        }
        // 重建 StatefulMainLoop（复用已装配的 provider/tools/tracer）
        StatefulMainLoop restored = com.openclaw.harness.web.HarnessRuntime.restoreStateful(
                provider, tools, new com.openclaw.harness.prompt.PromptBuilder("."),
                session.getMeta().getTaskDescription(), session.messages(), costTracker, tracer);
        return ResponseEntity.ok().body(new LinkedHashMap<String, Object>() {{
            put("session_id", id);
            put("message_count", session.messages().size());
        }});
    }

    // ── 内部 ─────────────────────────────────────────────────

    private LoopResult run(String message, String sessionId, SseEmitter emitter) {
        LoopResult result;
        if (sessionId == null || sessionId.isEmpty()) {
            result = mainLoop.run(message);
        } else {
            result = statefulMainLoop.run(message);
        }
        if (emitter == null && sessionId != null && !sessionId.isEmpty()) {
            persist(sessionId, result);
        }
        return result;
    }

    private void runStreaming(String message, String sessionId, SseEmitter emitter) throws IOException {
        MainLoop loop = (sessionId == null || sessionId.isEmpty())
                ? withEvents(mainLoop, emitter) : withEvents(statefulMainLoop, emitter);

        LoopResult result = loop.run(message);

        Map<String, Object> done = new LinkedHashMap<>();
        done.put("status", result.getStatus().value());
        done.put("content", result.getContent());
        done.put("stats", result.getStats().toMap());
        emitter.send(SseEmitter.event().name("done")
                .data(com.openclaw.harness.util.Json.stringify(done), MediaType.APPLICATION_JSON));
        if (sessionId != null && !sessionId.isEmpty()) {
            persist(sessionId, result);
        }
    }

    /** 挂上事件转发（turn_start / token_delta / tool_call / tool_result / token_update / compaction → SSE）。 */
    private MainLoop withEvents(MainLoop loop, SseEmitter emitter) {
        loop.on("turn_start", args -> send(emitter, "turn_start", args[0], args[1]));
        loop.on("token_delta", args -> send(emitter, "token_delta", args[0]));
        loop.on("tool_call", args -> send(emitter, "tool_call", args[0], args[1]));
        loop.on("tool_result", args -> send(emitter, "tool_result", args[0], args[1]));
        loop.on("token_update", args -> send(emitter, "token_update", args[0], args[1], args[2], args[3]));
        loop.on("compaction", args -> send(emitter, "compaction", args[0]));
        loop.on("checkpoint", args -> send(emitter, "checkpoint", args[0], args[1]));
        return loop;
    }

    private void send(SseEmitter emitter, String event, Object... payloads) {
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            for (Object payload : payloads) {
                if (payload instanceof Map) {
                    data.putAll((Map<String, Object>) payload);
                }
            }
            emitter.send(SseEmitter.event().name(event).data(com.openclaw.harness.util.Json.stringify(data),
                    MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            // 客户端断开等场景，忽略
        }
    }

    private void persist(String sessionId, LoopResult result) {
        SessionManager.Session session = sessionManager.load(sessionId);
        if (session == null || session.getMeta() == null) {
            session = sessionManager.create(sessionId);
        }
        session.getMeta().setTurns(result.getStats().getTurns());
        session.getMeta().setTotalTokens(result.getStats().getTotalTokens());
        session.getMeta().setErrorCount(result.getStats().getErrorCount());
        session.saveMeta();
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("role", "user");
        user.put("content", "[final result]");
        session.appendMessage(user);
    }

    private Map<String, Object> toResponse(LoopResult result) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", result.getStatus().value());
        response.put("success", result.isSuccess());
        response.put("content", result.getContent());
        response.put("stats", result.getStats().toMap());
        if (result.getError() != null) {
            response.put("error", result.getError().getMessage());
        }
        return response;
    }
}
