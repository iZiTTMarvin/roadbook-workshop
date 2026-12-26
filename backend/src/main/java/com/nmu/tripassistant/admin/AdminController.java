package com.nmu.tripassistant.admin;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.nmu.tripassistant.agent.dto.Critique;
import com.nmu.tripassistant.agent.llm.StructuredLlm;
import com.nmu.tripassistant.agent.trace.AiAgentTrace;
import com.nmu.tripassistant.agent.trace.AiAgentTraceMapper;
import com.nmu.tripassistant.amap.AmapProperties;
import com.nmu.tripassistant.common.api.ApiResult;
import com.nmu.tripassistant.common.exception.BizException;
import com.nmu.tripassistant.common.util.Jsons;
import com.nmu.tripassistant.guide.entity.PoiGuideFavorite;
import com.nmu.tripassistant.guide.service.FavoriteGuideService;
import com.nmu.tripassistant.trip.entity.TripPlanVersion;
import com.nmu.tripassistant.trip.entity.TripTaskSession;
import com.nmu.tripassistant.trip.mapper.TripPlanVersionMapper;
import com.nmu.tripassistant.trip.mapper.TripTaskSessionMapper;
import com.nmu.tripassistant.user.entity.SysUser;
import com.nmu.tripassistant.user.mapper.SysUserMapper;
import com.nmu.tripassistant.ws.TripProgressHub;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private static final Logger log = LoggerFactory.getLogger(AdminController.class);

    private final SysUserMapper userMapper;
    private final TripTaskSessionMapper sessionMapper;
    private final TripPlanVersionMapper versionMapper;
    private final AiAgentTraceMapper traceMapper;
    private final FavoriteGuideService guideService;
    private final StringRedisTemplate redis;
    private final AmapProperties amapProperties;
    private final StructuredLlm llm;
    private final TripProgressHub hub;

    public AdminController(SysUserMapper userMapper, TripTaskSessionMapper sessionMapper,
                           TripPlanVersionMapper versionMapper, AiAgentTraceMapper traceMapper,
                           FavoriteGuideService guideService, StringRedisTemplate redis,
                           AmapProperties amapProperties, StructuredLlm llm, TripProgressHub hub) {
        this.userMapper = userMapper;
        this.sessionMapper = sessionMapper;
        this.versionMapper = versionMapper;
        this.traceMapper = traceMapper;
        this.guideService = guideService;
        this.redis = redis;
        this.amapProperties = amapProperties;
        this.llm = llm;
        this.hub = hub;
    }

    @GetMapping("/users")
    public ApiResult<List<SysUser>> users() {
        List<SysUser> list = userMapper.selectList(new LambdaQueryWrapper<SysUser>().orderByDesc(SysUser::getId));
        list.forEach(u -> u.setPassword(null));
        return ApiResult.ok(list);
    }

    @PutMapping("/users/{id}/status")
    public ApiResult<Void> toggleUser(@PathVariable Long id, @RequestBody Map<String, Integer> body) {
        SysUser user = userMapper.selectById(id);
        if (user == null) {
            throw new BizException(404, "用户不存在");
        }
        int status = body != null && body.get("status") != null && body.get("status") == 0 ? 0 : 1;
        long currentId = StpUtil.getLoginIdAsLong();
        if (id.equals(currentId) && status == 0) {
            throw new BizException(400, "不能停用当前登录的管理员账号");
        }
        userMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, id)
                .set(SysUser::getStatus, status)
                .set(SysUser::getUpdatedAt, LocalDateTime.now()));
        if (status == 0) {
            StpUtil.kickout(id);
            hub.closeUserSessions(id);
        }
        return ApiResult.ok();
    }

    @GetMapping("/tasks")
    public ApiResult<List<TripTaskSession>> tasks() {
        return ApiResult.ok(sessionMapper.selectList(new LambdaQueryWrapper<TripTaskSession>()
                .orderByDesc(TripTaskSession::getCreatedAt)));
    }

    @GetMapping("/guides")
    public ApiResult<List<PoiGuideFavorite>> guides(@RequestParam(required = false) String city) {
        return ApiResult.ok(guideService.guides(city));
    }

    @PostMapping("/guides")
    public ApiResult<PoiGuideFavorite> saveGuide(@RequestBody PoiGuideFavorite body) {
        return ApiResult.ok(guideService.saveGuide(body));
    }

    @DeleteMapping("/guides/{id}")
    public ApiResult<Void> deleteGuide(@PathVariable Long id) {
        guideService.deleteGuide(id);
        return ApiResult.ok();
    }

    /**
     * 仅清理高德数据缓存键（amap:live:* / amap:mock:*），保留限流计数器 amap:qps:*。
     */
    @PostMapping("/guides/cache/refresh")
    public ApiResult<Map<String, Integer>> refreshCache() {
        int removed = 0;
        if (redis != null) {
            for (String pattern : List.of("amap:live:*", "amap:mock:*")) {
                removed += scanAndDelete(pattern);
            }
        }
        return ApiResult.ok(Map.of("removedKeys", removed));
    }

    private int scanAndDelete(String pattern) {
        int removed = 0;
        List<String> batch = new ArrayList<>();
        ScanOptions options = ScanOptions.scanOptions().match(pattern).count(200).build();
        try (Cursor<String> cursor = redis.scan(options)) {
            while (cursor.hasNext()) {
                batch.add(cursor.next());
                if (batch.size() >= 100) {
                    Long n = redis.delete(batch);
                    removed += n == null ? 0 : n.intValue();
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) {
                Long n = redis.delete(batch);
                removed += n == null ? 0 : n.intValue();
            }
        } catch (Exception e) {
            log.warn("redis scan/delete {} failed: {}", pattern, e.getMessage());
        }
        return removed;
    }

    @GetMapping("/traces")
    public ApiResult<List<AiAgentTrace>> traces(@RequestParam(required = false) String taskId,
                                                @RequestParam(required = false) String agentName,
                                                @RequestParam(required = false) String status) {
        LambdaQueryWrapper<AiAgentTrace> q = new LambdaQueryWrapper<AiAgentTrace>()
                .orderByDesc(AiAgentTrace::getId)
                .last("LIMIT 300");
        if (taskId != null && !taskId.isBlank()) {
            q.eq(AiAgentTrace::getTaskId, taskId.trim());
        }
        if (agentName != null && !agentName.isBlank()) {
            q.eq(AiAgentTrace::getAgentName, agentName.trim());
        }
        if (status != null && !status.isBlank()) {
            q.eq(AiAgentTrace::getStatus, status.trim());
        }
        return ApiResult.ok(traceMapper.selectList(q));
    }

    @GetMapping("/quota")
    public ApiResult<Map<String, Object>> quota() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("amapMock", !amapProperties.realEnabled());
        map.put("amapJsKeyConfigured", amapProperties.getJsKey() != null && !amapProperties.getJsKey().isBlank());
        map.put("amapQps", amapProperties.getQps());
        map.put("amapCacheTtl", amapProperties.getCacheTtlSeconds());
        map.put("llmEnabled", llm.enabled());
        map.put("llmModel", llm.modelName());
        map.put("userCount", userMapper.selectCount(null));
        map.put("taskCount", sessionMapper.selectCount(null));
        map.put("traceCount", traceMapper.selectCount(null));
        LocalDateTime startOfDay = LocalDate.now().atStartOfDay();
        map.put("todayTraceCount", traceMapper.selectCount(new LambdaQueryWrapper<AiAgentTrace>()
                .ge(AiAgentTrace::getCreatedAt, startOfDay)));
        Long sumTokens = traceMapper.sumTokenUsage();
        map.put("totalTokens", sumTokens == null ? 0L : sumTokens);
        map.put("redisPing", pingRedis());
        return ApiResult.ok(map);
    }

    /**
     * MULTI vs SINGLE 对比实验指标聚合接口。
     * 按单次最新落库轮次切片统计 Trace（隔离多轮澄清与微调混叠），使 MULTI 与 SINGLE 指标口径严格对齐。
     */
    @GetMapping("/metrics")
    public ApiResult<Map<String, Object>> metrics() {
        List<TripTaskSession> allTasks = sessionMapper.selectList(new LambdaQueryWrapper<TripTaskSession>()
                .orderByDesc(TripTaskSession::getCreatedAt)
                .last("LIMIT 100"));
        List<String> taskIds = allTasks.stream().map(TripTaskSession::getTaskId).toList();
        Map<String, List<AiAgentTrace>> traceByTask = taskIds.isEmpty() ? Map.of() :
                traceMapper.selectList(new LambdaQueryWrapper<AiAgentTrace>().in(AiAgentTrace::getTaskId, taskIds))
                        .stream().collect(Collectors.groupingBy(AiAgentTrace::getTaskId));
        Map<String, TripPlanVersion> latestVerByTask = new HashMap<>();
        if (!taskIds.isEmpty()) {
            for (TripPlanVersion v : versionMapper.selectList(new LambdaQueryWrapper<TripPlanVersion>()
                    .in(TripPlanVersion::getTaskId, taskIds))) {
                TripPlanVersion prev = latestVerByTask.get(v.getTaskId());
                if (prev == null || v.getVersionNo() > prev.getVersionNo()) {
                    latestVerByTask.put(v.getTaskId(), v);
                }
            }
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        for (TripTaskSession t : allTasks) {
            if (t.getLatestVersion() == null || t.getLatestVersion() == 0) {
                continue;
            }
            List<AiAgentTrace> singleRunTraces = sliceLatestRunTraces(traceByTask.getOrDefault(t.getTaskId(), List.of()));
            int latencyMs = singleRunTraces.stream().filter(x -> x.getToolName() == null)
                    .mapToInt(x -> x.getLatencyMs() == null ? 0 : x.getLatencyMs()).sum();
            long toolCalls = singleRunTraces.stream().filter(x -> x.getToolName() != null && !x.getToolName().isBlank()).count();
            long replans = singleRunTraces.stream()
                    .filter(x -> "Critic".equals(x.getAgentName())
                            && ("reject".equals(x.getStatus())
                            || (x.getMessage() != null && x.getMessage().contains("route=replan"))))
                    .count();
            int tokens = singleRunTraces.stream().mapToInt(x -> x.getTokenUsage() == null ? 0 : x.getTokenUsage()).sum();

            TripPlanVersion ver = latestVerByTask.get(t.getTaskId());
            Critique critique = safeParseCritique(ver == null ? null : ver.getCritiqueJson());
            int verified = critique == null ? 0 : critique.poiVerified();
            int total = critique == null ? 0 : critique.poiTotal();
            double verifyRate = total > 0 ? Math.round((verified * 1000.0) / total) / 10.0 : 0.0;
            boolean passed = critique != null && critique.passed();

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("taskId", t.getTaskId());
            item.put("destination", t.getDestination());
            item.put("days", t.getDays());
            item.put("planMode", t.getPlanMode());
            item.put("status", t.getStatus());
            item.put("versions", t.getLatestVersion());
            item.put("latencyMs", latencyMs);
            item.put("toolCalls", toolCalls);
            item.put("replans", replans);
            item.put("poiVerified", verified);
            item.put("poiTotal", total);
            item.put("verifyRate", verifyRate);
            item.put("passed", passed);
            item.put("tokens", tokens);
            item.put("createdAt", t.getCreatedAt());
            rows.add(item);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("MULTI", aggregateMode(rows, "MULTI"));
        summary.put("SINGLE", aggregateMode(rows, "SINGLE"));
        return ApiResult.ok(Map.of("summary", summary, "rows", rows));
    }

    /**
     * 按时间/ID 顺序切出最近一次完整入口（IntentRouter 或 LocalPatch）起的一轮 Trace，避免跨版本叠加失真。
     */
    static List<AiAgentTrace> sliceLatestRunTraces(List<AiAgentTrace> all) {
        if (all == null || all.isEmpty()) {
            return List.of();
        }
        List<AiAgentTrace> sorted = all.stream()
                .sorted(Comparator.comparing(AiAgentTrace::getId, Comparator.nullsLast(Long::compareTo)))
                .toList();
        int startIdx = 0;
        for (int i = sorted.size() - 1; i >= 0; i--) {
            AiAgentTrace t = sorted.get(i);
            if (t.getToolName() == null && ("IntentRouter".equals(t.getAgentName()) || "LocalPatch".equals(t.getAgentName()))) {
                startIdx = i;
                break;
            }
        }
        return sorted.subList(startIdx, sorted.size());
    }

    private Critique safeParseCritique(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return Jsons.fromJson(json, Critique.class);
        } catch (Exception e) {
            log.warn("malformed critique json skipped in metrics: {}", e.getMessage());
            return null;
        }
    }

    private Map<String, Object> aggregateMode(List<Map<String, Object>> rows, String mode) {
        List<Map<String, Object>> sub = rows.stream()
                .filter(r -> mode.equalsIgnoreCase(String.valueOf(r.get("planMode"))))
                .toList();
        int n = sub.size();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("count", n);
        if (n == 0) {
            m.put("avgLatencyMs", 0);
            m.put("avgToolCalls", 0.0);
            m.put("avgReplans", 0.0);
            m.put("avgVerifyRate", 0.0);
            m.put("passRate", 0.0);
            m.put("totalTokens", 0);
            return m;
        }
        m.put("avgLatencyMs", Math.round(sub.stream().mapToInt(r -> (Integer) r.get("latencyMs")).average().orElse(0)));
        m.put("avgToolCalls", round1(sub.stream().mapToLong(r -> (Long) r.get("toolCalls")).average().orElse(0)));
        m.put("avgReplans", round1(sub.stream().mapToLong(r -> (Long) r.get("replans")).average().orElse(0)));
        m.put("avgVerifyRate", round1(sub.stream().mapToDouble(r -> (Double) r.get("verifyRate")).average().orElse(0)));
        m.put("passRate", round1(sub.stream().filter(r -> Boolean.TRUE.equals(r.get("passed"))).count() * 100.0 / n));
        m.put("totalTokens", sub.stream().mapToInt(r -> (Integer) r.get("tokens")).sum());
        return m;
    }

    private double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private boolean pingRedis() {
        if (redis == null) {
            return false;
        }
        RedisConnectionFactory factory = redis.getConnectionFactory();
        if (factory == null) {
            return false;
        }
        try (RedisConnection conn = factory.getConnection()) {
            String pong = conn.ping();
            return pong != null && !pong.isBlank();
        } catch (Exception e) {
            return false;
        }
    }
}
