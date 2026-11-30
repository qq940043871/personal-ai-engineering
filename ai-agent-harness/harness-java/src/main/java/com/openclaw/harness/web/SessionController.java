package com.openclaw.harness.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.openclaw.harness.session.SessionManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Session API（Python 版 web.py 的会话端点对应物）。
 */
@RestController
@RequestMapping("/api/sessions")
public class SessionController {

    private final SessionManager sessionManager;

    @Autowired
    public SessionController(SessionManager sessionManager) {
        this.sessionManager = sessionManager;
    }

    /** 列出所有会话。 */
    @GetMapping
    public Map<String, Object> list() {
        List<SessionManager.SessionMeta> sessions = sessionManager.listSessions();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("sessions", sessions);
        response.put("count", sessions.size());
        return response;
    }

    /** 查看会话消息历史。 */
    @GetMapping("/{id}/messages")
    public ResponseEntity<Map<String, Object>> messages(@PathVariable String id) {
        SessionManager.Session session = sessionManager.load(id);
        if (session == null || session.getMeta() == null) {
            return ResponseEntity.notFound().build();
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("session_id", id);
        response.put("meta", session.getMeta());
        response.put("messages", session.messages());
        return ResponseEntity.ok(response);
    }
}
