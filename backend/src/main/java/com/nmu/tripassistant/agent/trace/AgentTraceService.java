package com.nmu.tripassistant.agent.trace;

import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
public class AgentTraceService {

    private final AiAgentTraceMapper mapper;

    public AgentTraceService(AiAgentTraceMapper mapper) {
        this.mapper = mapper;
    }

    public void agent(String taskId, String agent, String summary, int latencyMs, String status, String message) {
        save(taskId, agent, summary, null, null, latencyMs, null, status, message);
    }

    public void agent(String taskId, String agent, String summary, int latencyMs, Integer tokens, String status, String message) {
        save(taskId, agent, summary, null, null, latencyMs, tokens, status, message);
    }

    public void tool(String taskId, String agent, String tool, String params, int latencyMs, String status, String message) {
        save(taskId, agent, null, tool, params, latencyMs, null, status, message);
    }

    public void save(String taskId, String agent, String summary, String tool, String params,
                     Integer latencyMs, Integer tokens, String status, String message) {
        AiAgentTrace row = new AiAgentTrace();
        row.setTaskId(taskId);
        row.setAgentName(agent);
        row.setPromptSummary(trim(summary, 500));
        row.setToolName(tool);
        row.setToolParams(trim(params, 1000));
        row.setLatencyMs(latencyMs);
        row.setTokenUsage(tokens);
        row.setStatus(status);
        row.setMessage(trim(message, 500));
        row.setCreatedAt(LocalDateTime.now());
        mapper.insert(row);
    }

    private String trim(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
