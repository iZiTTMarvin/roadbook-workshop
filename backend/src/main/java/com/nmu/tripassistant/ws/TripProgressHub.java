package com.nmu.tripassistant.ws;

import com.nmu.tripassistant.agent.dto.AgentEvent;
import com.nmu.tripassistant.common.util.Jsons;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.nmu.tripassistant.trip.service.TripChatTurnService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class TripProgressHub {

    private static final Logger log = LoggerFactory.getLogger(TripProgressHub.class);
    private static final int STRIPE_COUNT = 256;
    private static final int MAX_ACTIVE_RUN_CACHE = 4096;

    // 固定分段锁池：杜绝动态移除锁对象导致的并发锁失效竞态，同时避免锁表无限增长
    private final Object[] stripes = new Object[STRIPE_COUNT];
    private final Map<String, CopyOnWriteArrayList<WebSocketSession>> sessions = new ConcurrentHashMap<>();
    private final Map<String, String> activeRunIds = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> runSeqs = new ConcurrentHashMap<>();
    private final StringRedisTemplate redis;
    private volatile TripChatTurnService turnService;

    public TripProgressHub(StringRedisTemplate redis) {
        this.redis = redis;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Object();
        }
    }

    /**
     * 开启新一轮执行（新建规划 / 澄清续跑 / 局部微调）：重置当次 runId 并清空旧进度缓存，
     * 避免跨轮重连时旧的 plan.ready 被回放干扰本次状态机。
     */
    @Autowired(required = false)
    public void setTurnService(TripChatTurnService turnService) {
        this.turnService = turnService;
    }

    public String beginRun(String taskId) {
        return beginRun(taskId, null, null);
    }

    public String beginRun(String taskId, String userInput, String kind) {
        String runId = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        synchronized (lockFor(taskId)) {
            evictIfOversized();
            activeRunIds.put(taskId, runId);
            runSeqs.put(taskId, new AtomicLong(0));
            deleteRedisHistory(taskId);
        }
        if (turnService != null && userInput != null) {
            turnService.startTurn(taskId, runId, userInput, kind);
        }
        return runId;
    }

    public void labelRun(String taskId, String userInput, String kind) {
        TripChatTurnService recorder = turnService;
        String runId = activeRunIds.get(taskId);
        if (recorder != null && runId != null) {
            recorder.labelRun(taskId, runId, userInput, kind);
        }
    }

    public String currentRunId(String taskId) {
        return activeRunIds.get(taskId);
    }

    public void register(String taskId, WebSocketSession session) {
        synchronized (lockFor(taskId)) {
            List<String> history = readRedisHistory(taskId);
            for (String json : history) {
                sendRaw(session, json);
            }
            sessions.computeIfAbsent(taskId, k -> new CopyOnWriteArrayList<>()).add(session);
        }
    }

    public void unregister(String taskId, WebSocketSession session) {
        synchronized (lockFor(taskId)) {
            sessions.computeIfPresent(taskId, (k, list) -> {
                list.remove(session);
                return list.isEmpty() ? null : list;
            });
        }
    }

    public void clearTask(String taskId) {
        if (taskId == null) {
            return;
        }
        synchronized (lockFor(taskId)) {
            activeRunIds.remove(taskId);
            runSeqs.remove(taskId);
            deleteRedisHistory(taskId);
        }
    }

    /**
     * 管理员停用用户时，主动关闭该用户的所有活跃进度通道连接。
     */
    public void closeUserSessions(Long userId) {
        if (userId == null) {
            return;
        }
        for (Map.Entry<String, CopyOnWriteArrayList<WebSocketSession>> entry : sessions.entrySet()) {
            for (WebSocketSession s : entry.getValue()) {
                Object uid = s.getAttributes().get("loginId");
                if (Objects.equals(uid, userId) && s.isOpen()) {
                    try {
                        s.close(CloseStatus.POLICY_VIOLATION);
                    } catch (IOException e) {
                        log.debug("close ws for disabled user {} failed: {}", userId, e.getMessage());
                    }
                }
            }
        }
    }

    public void started(String taskId, String agent, String message) {
        emit(AgentEvent.of("agent.started", taskId, agent, message));
    }

    public void finished(String taskId, String agent, String message) {
        finished(taskId, agent, message, null);
    }

    public void finished(String taskId, String agent, String message, Object payload) {
        emit(new AgentEvent("agent.finished", taskId, agent, null, message, payload, java.time.Instant.now(), null, null));
    }

    public void tool(String taskId, String agent, String tool, String message) {
        emit(AgentEvent.tool(taskId, agent, tool, message));
    }

    public void toolDone(String taskId, String agent, String tool, String message, java.util.Map<String, Object> meta) {
        emit(new AgentEvent("tool.finished", taskId, agent, tool, message, meta, java.time.Instant.now(), null, null));
    }

    public void clarify(String taskId, Object payload) {
        emit(new AgentEvent("need.clarify", taskId, "IntentRouter", null, "需要补充信息", payload, java.time.Instant.now(), null, null));
    }

    public void ready(String taskId, String message) {
        emit(AgentEvent.of("plan.ready", taskId, "Persist", message));
    }

    public void failed(String taskId, String message) {
        emit(AgentEvent.of("plan.failed", taskId, "Graph", message));
    }

    public void emit(AgentEvent event) {
        String taskId = event.taskId();
        AgentEvent enriched;
        synchronized (lockFor(taskId)) {
            String runId = activeRunIds.computeIfAbsent(taskId, k -> "init");
            long seq = runSeqs.computeIfAbsent(taskId, k -> new AtomicLong(0)).incrementAndGet();
            enriched = event.withMeta(runId, seq);
            String json = Jsons.toJson(enriched);
            appendRedisHistory(taskId, json);
            CopyOnWriteArrayList<WebSocketSession> list = sessions.get(taskId);
            if (list != null) {
                for (WebSocketSession session : list) {
                    sendRaw(session, json);
                }
            }
        }
        TripChatTurnService recorder = turnService;
        if (recorder != null) {
            recorder.onEvent(enriched);
        }
    }

    private Object lockFor(String taskId) {
        int idx = (taskId == null ? 0 : taskId.hashCode()) & (STRIPE_COUNT - 1);
        return stripes[idx];
    }

    private void evictIfOversized() {
        if (activeRunIds.size() > MAX_ACTIVE_RUN_CACHE) {
            activeRunIds.keySet().removeIf(id -> !sessions.containsKey(id));
            runSeqs.keySet().removeIf(id -> !activeRunIds.containsKey(id));
        }
    }

    private void appendRedisHistory(String taskId, String json) {
        if (redis == null) {
            return;
        }
        try {
            redis.opsForList().rightPush(key(taskId), json);
            redis.opsForList().trim(key(taskId), -60, -1);
            redis.expire(key(taskId), Duration.ofHours(6));
        } catch (Exception e) {
            log.debug("redis append progress skipped: {}", e.getMessage());
        }
    }

    private List<String> readRedisHistory(String taskId) {
        if (redis == null) {
            return List.of();
        }
        try {
            List<String> list = redis.opsForList().range(key(taskId), 0, -1);
            return list == null ? List.of() : list;
        } catch (Exception e) {
            log.debug("redis read progress skipped: {}", e.getMessage());
            return List.of();
        }
    }

    private void deleteRedisHistory(String taskId) {
        if (redis == null) {
            return;
        }
        try {
            redis.delete(key(taskId));
        } catch (Exception e) {
            log.debug("redis delete progress skipped: {}", e.getMessage());
        }
    }

    private void sendRaw(WebSocketSession session, String json) {
        if (session == null || !session.isOpen()) {
            return;
        }
        synchronized (session) {
            try {
                session.sendMessage(new TextMessage(json));
            } catch (IOException e) {
                log.debug("ws send failed: {}", e.getMessage());
            }
        }
    }

    private String key(String taskId) {
        return "trip:progress:" + taskId;
    }
}
