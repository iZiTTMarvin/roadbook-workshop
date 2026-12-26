package com.nmu.tripassistant.trip.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.nmu.tripassistant.agent.dto.AgentEvent;
import com.nmu.tripassistant.common.util.Jsons;
import com.nmu.tripassistant.trip.entity.TripChatTurn;
import com.nmu.tripassistant.trip.entity.TripTaskSession;
import com.nmu.tripassistant.trip.mapper.TripChatTurnMapper;
import com.nmu.tripassistant.trip.mapper.TripTaskSessionMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 按 runId 记录每一轮对话的输入、终态与事件流：运行期只在内存追加，仅在开始与终态各写一次库。
 * 持久化失败只记日志，绝不阻断状态图执行或 WebSocket 进度推送。
 */
@Service
public class TripChatTurnService {

    private static final Logger log = LoggerFactory.getLogger(TripChatTurnService.class);
    private static final int MAX_EVENTS_PER_TURN = 400;
    private static final int MAX_OPEN_BUFFERS = 512;
    private static final Set<String> TERMINAL_TYPES = Set.of("plan.ready", "plan.failed", "need.clarify");

    private final TripChatTurnMapper turnMapper;
    private final TripTaskSessionMapper sessionMapper;
    private final JdbcTemplate jdbc;

    private final Map<String, ConcurrentLinkedQueue<AgentEvent>> buffers = new ConcurrentHashMap<>();
    private final Set<String> activeKeys = ConcurrentHashMap.newKeySet();
    private final Set<String> finalizedKeys = Collections.synchronizedSet(
            Collections.newSetFromMap(new LinkedHashMap<String, Boolean>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    return size() > 4096;
                }
            })
    );

    public TripChatTurnService(TripChatTurnMapper turnMapper, TripTaskSessionMapper sessionMapper, DataSource dataSource) {
        this.turnMapper = turnMapper;
        this.sessionMapper = sessionMapper;
        this.jdbc = new JdbcTemplate(dataSource);
    }

    @PostConstruct
    public void ensureTable() {
        try {
            jdbc.execute("""
                    CREATE TABLE IF NOT EXISTS trip_chat_turn (
                        id              BIGINT PRIMARY KEY AUTO_INCREMENT,
                        task_id         VARCHAR(64)  NOT NULL,
                        run_id          VARCHAR(32)  NOT NULL,
                        turn_no         INT          NOT NULL,
                        kind            VARCHAR(16)  NOT NULL DEFAULT 'patch',
                        user_input      TEXT         NOT NULL,
                        status          VARCHAR(24)  NOT NULL DEFAULT 'RUNNING',
                        version_no      INT          DEFAULT NULL,
                        events_json     MEDIUMTEXT,
                        clarify_json    JSON         DEFAULT NULL,
                        started_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        finished_at     DATETIME     DEFAULT NULL,
                        duration_ms     BIGINT       DEFAULT NULL,
                        UNIQUE KEY uk_task_run (task_id, run_id),
                        INDEX idx_turn_task (task_id, turn_no)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                    """);
        } catch (Exception e) {
            log.warn("ensure trip_chat_turn table skipped: {}", e.getMessage());
        }
    }

    public void startTurn(String taskId, String runId, String userInput, String kind) {
        if (taskId == null || runId == null) return;
        String key = key(taskId, runId);
        finalizedKeys.remove(key);
        buffers.put(key, new ConcurrentLinkedQueue<>());
        activeKeys.add(key);
        evictIdleBuffers();
        try {
            TripChatTurn row = new TripChatTurn();
            row.setTaskId(taskId);
            row.setRunId(runId);
            Long count = turnMapper.selectCount(new QueryWrapper<TripChatTurn>()
                    .eq("task_id", taskId));
            row.setTurnNo((count == null ? 0 : count.intValue()) + 1);
            row.setKind(kind == null ? "create" : kind);
            row.setUserInput(safeText(userInput, 4000));
            row.setStatus("RUNNING");
            row.setStartedAt(LocalDateTime.now());
            try {
                turnMapper.insert(row);
            } catch (DuplicateKeyException ignored) {
                // 同一 runId 重复初始化时保持已有行
            }
        } catch (Exception e) {
            log.warn("start chat turn failed task={} run={}: {}", taskId, runId, e.getMessage());
        }
    }

    public void labelRun(String taskId, String runId, String userInput, String kind) {
        if (taskId == null || runId == null) return;
        String key = key(taskId, runId);
        finalizedKeys.remove(key);
        buffers.putIfAbsent(key, new ConcurrentLinkedQueue<>());
        activeKeys.add(key);
        try {
            int updated = turnMapper.update(null, new UpdateWrapper<TripChatTurn>()
                    .eq("task_id", taskId)
                    .eq("run_id", runId)
                    .eq("status", "RUNNING")
                    .set("user_input", safeText(userInput, 4000))
                    .set("kind", kind == null ? "patch" : kind));
            if (updated == 0) {
                startTurn(taskId, runId, userInput, kind);
            }
        } catch (Exception e) {
            log.warn("label chat turn failed task={} run={}: {}", taskId, runId, e.getMessage());
        }
    }

    public void onEvent(AgentEvent event) {
        if (event == null || event.taskId() == null || event.runId() == null) return;
        String key = key(event.taskId(), event.runId());
        if (finalizedKeys.contains(key)) return;

        ConcurrentLinkedQueue<AgentEvent> queue = buffers.get(key);
        if (queue == null) {
            // 重启后收到仍在运行轮次的事件：非终态事件也放入缓冲，等待终态一并落库
            queue = buffers.computeIfAbsent(key, k -> new ConcurrentLinkedQueue<>());
            activeKeys.add(key);
        }
        if (queue.size() < MAX_EVENTS_PER_TURN * 2) {
            queue.offer(event);
        }
        if (TERMINAL_TYPES.contains(event.type())) {
            flush(event.taskId(), event.runId(), event);
        }
    }

    private void flush(String taskId, String runId, AgentEvent terminal) {
        String key = key(taskId, runId);
        activeKeys.remove(key);
        ConcurrentLinkedQueue<AgentEvent> queue = buffers.remove(key);
        finalizedKeys.add(key);
        try {
            TripChatTurn row = turnMapper.selectOne(new QueryWrapper<TripChatTurn>()
                    .eq("task_id", taskId)
                    .eq("run_id", runId)
                    .last("LIMIT 1"));
            if (row != null && !"RUNNING".equals(row.getStatus())) return;
            if (row == null) {
                row = new TripChatTurn();
            }

            TripTaskSession session = sessionMapper.selectOne(new QueryWrapper<TripTaskSession>()
                    .eq("task_id", taskId)
                    .last("LIMIT 1"));
            String sessionStatus = session != null ? session.getStatus() : null;
            String status;
            if ("plan.failed".equals(terminal.type()) || "FAILED".equals(sessionStatus)) {
                status = "FAILED";
            } else if ("need.clarify".equals(terminal.type()) || "CLARIFY".equals(sessionStatus)) {
                status = "CLARIFY";
            } else if ("WARN".equals(sessionStatus)) {
                status = "WARN";
            } else {
                status = "READY";
            }

            Integer versionNo = parseVersionNo(terminal.message());
            if (versionNo == null && ("READY".equals(status) || "WARN".equals(status)) && session != null) {
                versionNo = session.getLatestVersion();
            }

            List<AgentEvent> snapshot = queue == null ? new ArrayList<>() : new ArrayList<>(queue);
            if (snapshot.size() > MAX_EVENTS_PER_TURN) {
                snapshot = snapshot.subList(snapshot.size() - MAX_EVENTS_PER_TURN, snapshot.size());
            }
            LocalDateTime now = LocalDateTime.now();
            Long durationMs = row.getStartedAt() != null
                    ? Duration.between(row.getStartedAt(), now).toMillis()
                    : null;

            String eventsJson = Jsons.toJson(snapshot);
            String clarifyJson = null;
            if ("CLARIFY".equals(status)) {
                clarifyJson = terminal.payload() != null
                        ? Jsons.toJson(terminal.payload())
                        : (session != null ? session.getClarifyJson() : null);
            } else if ("FAILED".equals(status)) {
                clarifyJson = session != null && session.getClarifyJson() != null
                        ? session.getClarifyJson()
                        : Jsons.toJson(Map.of("error", terminal.message() == null ? "规划失败" : terminal.message()));
            }

            if (row.getId() == null) {
                Long count = turnMapper.selectCount(new QueryWrapper<TripChatTurn>().eq("task_id", taskId));
                LocalDateTime start = now.minusSeconds(1);
                row.setTaskId(taskId);
                row.setRunId(runId);
                row.setTurnNo((count == null ? 0 : count.intValue()) + 1);
                row.setKind("create");
                row.setUserInput(safeText(session != null ? session.getRawInput() : null, 4000));
                row.setStartedAt(start);
                row.setDurationMs(Duration.between(start, now).toMillis());
                row.setStatus(status);
                row.setVersionNo(versionNo);
                row.setEventsJson(eventsJson);
                row.setClarifyJson(clarifyJson);
                row.setFinishedAt(now);
                turnMapper.insert(row);
            } else {
                turnMapper.update(null, new UpdateWrapper<TripChatTurn>()
                        .eq("task_id", taskId)
                        .eq("run_id", runId)
                        .eq("status", "RUNNING")
                        .set("status", status)
                        .set("version_no", versionNo)
                        .set("events_json", eventsJson)
                        .set("clarify_json", clarifyJson)
                        .set("finished_at", now)
                        .set("duration_ms", durationMs));
            }
        } catch (Exception e) {
            log.warn("flush chat turn failed task={} run={}: {}", taskId, runId, e.getMessage());
        }
    }

    public List<TripChatTurn> listTurns(String taskId) {
        try {
            return turnMapper.selectList(new QueryWrapper<TripChatTurn>()
                    .eq("task_id", taskId)
                    .orderByAsc("turn_no", "id"));
        } catch (Exception e) {
            log.warn("list chat turns failed task={}: {}", taskId, e.getMessage());
            return List.of();
        }
    }

    public void deleteByTask(String taskId) {
        try {
            turnMapper.delete(new QueryWrapper<TripChatTurn>().eq("task_id", taskId));
        } catch (Exception e) {
            log.warn("delete chat turns failed task={}: {}", taskId, e.getMessage());
        }
        String prefix = taskId + ":";
        activeKeys.removeIf(k -> k.startsWith(prefix));
        buffers.keySet().removeIf(k -> k.startsWith(prefix));
        finalizedKeys.removeIf(k -> k.startsWith(prefix));
    }

    private Integer parseVersionNo(String message) {
        if (message == null) return null;
        String s = message.trim();
        if (s.startsWith("v") && s.length() > 1 && s.substring(1).chars().allMatch(Character::isDigit)) {
            try {
                return Integer.parseInt(s.substring(1));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private String key(String taskId, String runId) {
        return taskId + ":" + runId;
    }

    private String safeText(String text, int max) {
        String s = text == null || text.isBlank() ? "（表单条件提交）" : text.trim();
        return s.length() <= max ? s : s.substring(0, max);
    }

    private void evictIdleBuffers() {
        if (buffers.size() <= MAX_OPEN_BUFFERS) return;
        for (String k : buffers.keySet()) {
            if (!activeKeys.contains(k)) {
                buffers.remove(k);
            }
            if (buffers.size() <= MAX_OPEN_BUFFERS / 2) break;
        }
    }
}
