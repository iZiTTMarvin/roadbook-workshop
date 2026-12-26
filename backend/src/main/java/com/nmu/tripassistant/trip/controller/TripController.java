package com.nmu.tripassistant.trip.controller;

import com.nmu.tripassistant.agent.dto.TravelPreference;
import com.nmu.tripassistant.common.api.ApiResult;
import com.nmu.tripassistant.common.exception.BizException;
import com.nmu.tripassistant.common.util.Jsons;
import com.nmu.tripassistant.export.RoadbookExportService;
import com.nmu.tripassistant.trip.dto.CreateTripForm;
import com.nmu.tripassistant.trip.entity.TripDayItem;
import com.nmu.tripassistant.trip.entity.TripPlanVersion;
import com.nmu.tripassistant.trip.entity.TripTaskSession;
import com.nmu.tripassistant.trip.service.TripTaskService;
import com.nmu.tripassistant.user.entity.SysUser;
import com.nmu.tripassistant.user.service.UserService;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/trips")
public class TripController {

    private final TripTaskService tripTaskService;
    private final UserService userService;
    private final RoadbookExportService exportService;
    private final com.nmu.tripassistant.trip.service.TripChatTurnService chatTurnService;

    public TripController(TripTaskService tripTaskService, UserService userService, RoadbookExportService exportService,
                          com.nmu.tripassistant.trip.service.TripChatTurnService chatTurnService) {
        this.tripTaskService = tripTaskService;
        this.userService = userService;
        this.exportService = exportService;
        this.chatTurnService = chatTurnService;
    }

    @PostMapping
    public ApiResult<TripTaskSession> create(@Valid @RequestBody CreateTripForm form) {
        if ((form.destination() == null || form.destination().isBlank())
                && (form.naturalLanguage() == null || form.naturalLanguage().isBlank())) {
            throw new BizException(400, "请输入旅行需求描述或填写目的地");
        }
        SysUser user = userService.requireCurrent();
        // 先安全解析用户偏好，再写入 PLANNING 会话，避免反序列化异常留下永久 PLANNING 孤儿记录
        TravelPreference pref = safePreference(user.getPreferenceJson());
        TripTaskSession session = tripTaskService.create(user, form, pref);
        tripTaskService.runFull(user.getId(), session.getTaskId(), form, pref);
        return ApiResult.ok(session);
    }

    @GetMapping
    public ApiResult<List<TripTaskSession>> mine() {
        return ApiResult.ok(tripTaskService.mine(userService.requireCurrent().getId()));
    }

    @GetMapping("/{taskId}")
    public ApiResult<Map<String, Object>> detail(@PathVariable String taskId) {
        TripTaskSession session = owned(taskId);
        List<TripPlanVersion> versions = tripTaskService.versions(taskId);
        Integer ver = session.getLatestVersion();
        List<TripDayItem> items = ver == null || ver == 0 ? List.of() : tripTaskService.items(taskId, ver);
        return ApiResult.ok(Map.of(
                "session", session,
                "versions", versions,
                "items", items,
                "turns", chatTurnService.listTurns(taskId)
        ));
    }

    @GetMapping("/{taskId}/turns")
    public ApiResult<List<com.nmu.tripassistant.trip.entity.TripChatTurn>> turns(@PathVariable String taskId) {
        owned(taskId);
        return ApiResult.ok(chatTurnService.listTurns(taskId));
    }

    @DeleteMapping("/{taskId}")
    public ApiResult<Void> delete(@PathVariable String taskId) {
        owned(taskId);
        tripTaskService.deleteTask(taskId);
        chatTurnService.deleteByTask(taskId);
        return ApiResult.ok();
    }

    @GetMapping("/{taskId}/versions")
    public ApiResult<List<TripPlanVersion>> versions(@PathVariable String taskId) {
        owned(taskId);
        return ApiResult.ok(tripTaskService.versions(taskId));
    }

    @PostMapping("/{taskId}/messages")
    public ApiResult<Map<String, String>> patch(@PathVariable String taskId, @RequestBody Map<String, String> body) {
        TripTaskSession session = owned(taskId);
        String text = body == null ? null : body.getOrDefault("content", body.get("message"));
        if (text == null || text.isBlank()) {
            throw new BizException(400, "请输入补充或微调内容");
        }
        String clean = text.trim();
        if (clean.length() > 1000) {
            throw new BizException(400, "输入内容不能超过 1000 字");
        }
        boolean hasVersion = session.getLatestVersion() != null && session.getLatestVersion() > 0;
        // 仅当尚无已生成版本时，CLARIFY / FAILED 才走澄清续跑；已有合法版本时即使上次微调失败也走增量微调
        if (!hasVersion && ("CLARIFY".equals(session.getStatus()) || "FAILED".equals(session.getStatus()))) {
            String mergedRaw = (session.getRawInput() == null || session.getRawInput().isBlank())
                    ? clean : (session.getRawInput() + "\n" + clean);
            String runId = tripTaskService.acquireRunSlot(taskId, List.of("CLARIFY", "FAILED"), mergedRaw);
            tripTaskService.labelRun(taskId, clean, "clarify");
            tripTaskService.resumeClarify(session, mergedRaw);
            return ApiResult.ok(Map.of("action", "resume", "runId", runId));
        }
        if (!hasVersion) {
            throw new BizException(400, "当前任务尚无行程版本可微调");
        }
        String runId = tripTaskService.acquireRunSlot(taskId, List.of("READY", "WARN", "FAILED"), null);
        tripTaskService.labelRun(taskId, clean, "patch");
        tripTaskService.runPatch(taskId, clean);
        return ApiResult.ok(Map.of("action", "patch", "runId", runId));
    }

    @GetMapping("/{taskId}/export.md")
    public ResponseEntity<byte[]> exportMd(@PathVariable String taskId,
                                           @RequestParam(required = false) Integer version) {
        TripTaskSession session = owned(taskId);
        TripPlanVersion planVersion = resolveVersion(taskId, session, version);
        byte[] data = exportService.toMarkdown(session, planVersion).getBytes(StandardCharsets.UTF_8);
        String filename = "roadbook-v" + planVersion.getVersionNo() + ".md";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + filename)
                .contentType(MediaType.parseMediaType("text/markdown; charset=UTF-8"))
                .body(data);
    }

    @GetMapping("/{taskId}/export.html")
    public ResponseEntity<byte[]> exportHtml(@PathVariable String taskId,
                                             @RequestParam(required = false) Integer version) {
        TripTaskSession session = owned(taskId);
        TripPlanVersion planVersion = resolveVersion(taskId, session, version);
        byte[] data = exportService.toHtml(session, planVersion).getBytes(StandardCharsets.UTF_8);
        String filename = "roadbook-v" + planVersion.getVersionNo() + ".html";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + filename)
                .contentType(MediaType.parseMediaType("text/html; charset=UTF-8"))
                .body(data);
    }

    @GetMapping("/{taskId}/items")
    public ApiResult<List<TripDayItem>> items(@PathVariable String taskId, @RequestParam Integer version) {
        owned(taskId);
        return ApiResult.ok(tripTaskService.items(taskId, version));
    }

    private TravelPreference safePreference(String json) {
        if (json == null || json.isBlank()) {
            return TravelPreference.defaults();
        }
        try {
            TravelPreference p = Jsons.fromJson(json, TravelPreference.class);
            return p == null ? TravelPreference.defaults() : p;
        } catch (Exception e) {
            return TravelPreference.defaults();
        }
    }

    private TripTaskSession owned(String taskId) {
        TripTaskSession session = tripTaskService.must(taskId);
        SysUser user = userService.requireCurrent();
        if (!user.getId().equals(session.getUserId()) && !"ADMIN".equals(user.getRole())) {
            throw new BizException(403, "无权查看该任务");
        }
        return session;
    }

    private TripPlanVersion resolveVersion(String taskId, TripTaskSession session, Integer versionNo) {
        Integer target = versionNo != null ? versionNo : session.getLatestVersion();
        if (target == null || target == 0) {
            throw new BizException(400, "暂无路书可导出");
        }
        return tripTaskService.versions(taskId).stream()
                .filter(v -> target.equals(v.getVersionNo()))
                .findFirst()
                .orElseThrow(() -> new BizException(404, "指定路书版本不存在"));
    }
}
