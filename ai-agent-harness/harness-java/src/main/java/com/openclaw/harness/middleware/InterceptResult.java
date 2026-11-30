package com.openclaw.harness.middleware;

import java.util.ArrayList;
import java.util.List;

/**
 * 拦截结果（Python 版 harness/middleware.py 的 InterceptResult）。
 */
public class InterceptResult {

    private boolean allowed = true;
    private boolean modified = false;
    private Object modifiedValue;
    private String reason = "";
    private final List<String> suggestions = new ArrayList<>();
    private boolean requiresApproval;
    private String approvalId;

    /** 放行。 */
    public static InterceptResult allowed() {
        return new InterceptResult();
    }

    /** 拦截。 */
    public static InterceptResult denied(String reason) {
        return new InterceptResult().setAllowed(false).setReason(reason);
    }

    public boolean isAllowed() {
        return allowed;
    }

    public InterceptResult setAllowed(boolean allowed) {
        this.allowed = allowed;
        return this;
    }

    public boolean isModified() {
        return modified;
    }

    public InterceptResult setModified(boolean modified, Object modifiedValue) {
        this.modified = modified;
        this.modifiedValue = modifiedValue;
        return this;
    }

    public Object getModifiedValue() {
        return modifiedValue;
    }

    public String getReason() {
        return reason;
    }

    public InterceptResult setReason(String reason) {
        this.reason = reason;
        return this;
    }

    public List<String> getSuggestions() {
        return suggestions;
    }

    public boolean isRequiresApproval() {
        return requiresApproval;
    }

    public InterceptResult setRequiresApproval(boolean requiresApproval, String approvalId) {
        this.requiresApproval = requiresApproval;
        this.approvalId = approvalId;
        return this;
    }

    public String getApprovalId() {
        return approvalId;
    }
}
