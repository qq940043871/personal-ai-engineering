package com.openclaw.harness.loop;

/** Main Loop 执行状态（Python 版 LoopStatus）。 */
public enum LoopStatus {
    RUNNING("running"),
    COMPLETED("completed"),
    MAX_TURNS_REACHED("max_turns_reached"),
    ERROR("error"),
    STOPPED("stopped");

    private final String value;

    LoopStatus(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }
}
