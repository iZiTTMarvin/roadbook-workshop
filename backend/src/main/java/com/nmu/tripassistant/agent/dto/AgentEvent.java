package com.nmu.tripassistant.agent.dto;

import java.time.Instant;

public record AgentEvent(
        String type,
        String taskId,
        String agent,
        String tool,
        String message,
        Object payload,
        Instant ts,
        String runId,
        Long seq
) {
    public static AgentEvent of(String type, String taskId, String agent, String message) {
        return new AgentEvent(type, taskId, agent, null, message, null, Instant.now(), null, null);
    }

    public static AgentEvent tool(String taskId, String agent, String tool, String message) {
        return new AgentEvent("tool.called", taskId, agent, tool, message, null, Instant.now(), null, null);
    }

    public AgentEvent withMeta(String runId, long seq) {
        return new AgentEvent(type, taskId, agent, tool, message, payload, ts, runId, seq);
    }
}
