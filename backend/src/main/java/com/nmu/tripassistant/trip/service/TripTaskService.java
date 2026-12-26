package com.nmu.tripassistant.trip.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.nmu.tripassistant.agent.SingleAgentBaseline;
import com.nmu.tripassistant.agent.dto.ItineraryItem;
import com.nmu.tripassistant.agent.dto.TravelPreference;
import com.nmu.tripassistant.agent.dto.TripRequest;
import com.nmu.tripassistant.agent.graph.OverAllState;
import com.nmu.tripassistant.agent.graph.TripPlanningGraphs;
import com.nmu.tripassistant.agent.graph.TripStateKeys;
import com.nmu.tripassistant.agent.trace.AiAgentTrace;
import com.nmu.tripassistant.agent.trace.AiAgentTraceMapper;
import com.nmu.tripassistant.common.exception.BizException;
import com.nmu.tripassistant.common.util.Jsons;
import com.nmu.tripassistant.trip.dto.CreateTripForm;
import com.nmu.tripassistant.trip.entity.TripDayItem;
import com.nmu.tripassistant.trip.entity.TripPlanVersion;
import com.nmu.tripassistant.trip.entity.TripTaskSession;
import com.nmu.tripassistant.trip.mapper.TripDayItemMapper;
import com.nmu.tripassistant.trip.mapper.TripPlanVersionMapper;
import com.nmu.tripassistant.trip.mapper.TripTaskSessionMapper;
import com.nmu.tripassistant.user.entity.SysUser;
import com.nmu.tripassistant.ws.TripProgressHub;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class TripTaskService {

    private static final Logger log = LoggerFactory.getLogger(TripTaskService.class);

    /**
     * 向后兼容 TravelPreference 字段的会话请求快照，跨多轮澄清与微调保留完整约束，
     * 并用 explicit* 区分用户手填显式表单值与画像默认值，避免澄清续跑覆盖自然语言约束。
     */
    public record SessionSnapshot(
            String companions,
            String pace,
            String lodgingTier,
            String diet,
            List<String> interests,
            List<String> mustSee,
            List<String> avoid,
            String explicitCompanions,
            String explicitPace,
            String explicitLodgingTier,
            String explicitDiet
    ) {
        public TravelPreference toPreference() {
            TravelPreference d = TravelPreference.defaults();
            return new TravelPreference(
                    companions != null && !companions.isBlank() ? companions : d.companions(),
                    pace != null && !pace.isBlank() ? pace : d.pace(),
                    lodgingTier != null && !lodgingTier.isBlank() ? lodgingTier : d.lodgingTier(),
                    diet != null && !diet.isBlank() ? diet : d.diet(),
                    interests != null ? interests : d.interests()
            );
        }
    }

    private final TripTaskSessionMapper sessionMapper;
    private final TripPlanVersionMapper versionMapper;
    private final TripDayItemMapper itemMapper;
    private final AiAgentTraceMapper traceMapper;
    private final TripPlanningGraphs graphs;
    private final SingleAgentBaseline baseline;
    private final TripProgressHub hub;

    public TripTaskService(TripTaskSessionMapper sessionMapper, TripPlanVersionMapper versionMapper,
                           TripDayItemMapper itemMapper, AiAgentTraceMapper traceMapper,
                           TripPlanningGraphs graphs, SingleAgentBaseline baseline, TripProgressHub hub) {
        this.sessionMapper = sessionMapper;
        this.versionMapper = versionMapper;
        this.itemMapper = itemMapper;
        this.traceMapper = traceMapper;
        this.graphs = graphs;
        this.baseline = baseline;
        this.hub = hub;
    }

    public TripTaskSession create(SysUser user, CreateTripForm form, TravelPreference userPref) {
        TravelPreference basePref = userPref == null ? TravelPreference.defaults() : userPref;
        TripTaskSession session = new TripTaskSession();
        session.setTaskId(UUID.randomUUID().toString().replace("-", ""));
        session.setUserId(user.getId());
        session.setDestination(form.destination());
        session.setStartDate(parseDateOrNull(form.startDate()));
        session.setEndDate(parseDateOrNull(form.endDate()));
        session.setDays(form.days());
        session.setTransport(form.transport());
        session.setLodging(form.lodgingTier());
        session.setBudgetLimit(form.budgetLimit());
        session.setRawInput(form.naturalLanguage());
        session.setPlanMode(form.planMode() == null || form.planMode().isBlank() ? "MULTI" : form.planMode().toUpperCase());
        session.setStatus("PLANNING");
        session.setLatestVersion(0);
        session.setPreferenceSnapshot(buildInitialSnapshot(form, basePref));
        session.setCreatedAt(LocalDateTime.now());
        session.setUpdatedAt(LocalDateTime.now());
        sessionMapper.insert(session);
        hub.beginRun(session.getTaskId(), displayInput(form), "create");
        return session;
    }

    private String displayInput(CreateTripForm form) {
        if (form.naturalLanguage() != null && !form.naturalLanguage().isBlank()) {
            return form.naturalLanguage().trim();
        }
        StringBuilder sb = new StringBuilder();
        if (form.destination() != null) sb.append(form.destination()).append(' ');
        if (form.days() != null) sb.append(form.days()).append("天");
        if (form.budgetLimit() != null) sb.append(" 预算¥").append(form.budgetLimit());
        return sb.toString().trim();
    }

    public void labelRun(String taskId, String userInput, String kind) {
        hub.labelRun(taskId, userInput, kind);
    }

    /**
     * 原子 CAS 抢占任务进入 PLANNING 状态，阻断同一任务的并发微调或澄清重入，并返回新 runId。
     */
    public String acquireRunSlot(String taskId, List<String> allowedFromStatuses, String newRawInput) {
        LambdaUpdateWrapper<TripTaskSession> wrapper = new LambdaUpdateWrapper<TripTaskSession>()
                .eq(TripTaskSession::getTaskId, taskId)
                .in(TripTaskSession::getStatus, allowedFromStatuses)
                .set(TripTaskSession::getStatus, "PLANNING")
                .set(TripTaskSession::getUpdatedAt, LocalDateTime.now());
        if (newRawInput != null) {
            wrapper.set(TripTaskSession::getRawInput, newRawInput);
        }
        int updated = sessionMapper.update(null, wrapper);
        if (updated == 0) {
            throw new BizException(409, "当前任务正在编排中或状态不允许该操作，请稍候");
        }
        return hub.beginRun(taskId);
    }

    public String currentRunId(String taskId) {
        return hub.currentRunId(taskId);
    }

    @Async("tripExecutor")
    public void runFull(Long userId, String taskId, CreateTripForm form, TravelPreference preference) {
        executeFullInternal(userId, taskId, form, preference);
    }

    /**
     * 在原 CLARIFY / 首轮 FAILED 任务上合并用户补充内容后继续执行完整规划，保留首次表单约束。
     */
    @Async("tripExecutor")
    public void resumeClarify(TripTaskSession session, String mergedRawInput) {
        String taskId = session.getTaskId();
        try {
            SessionSnapshot snap = parseSnapshot(session.getPreferenceSnapshot());
            TravelPreference pref = snap.toPreference();
            CreateTripForm form = new CreateTripForm(
                    session.getDestination(),
                    session.getStartDate() == null ? null : session.getStartDate().toString(),
                    session.getEndDate() == null ? null : session.getEndDate().toString(),
                    session.getDays(),
                    session.getBudgetLimit(),
                    snap.explicitCompanions(),
                    snap.explicitPace(),
                    session.getLodging() != null ? session.getLodging() : snap.explicitLodgingTier(),
                    snap.explicitDiet(),
                    session.getTransport(),
                    snap.mustSee() == null ? List.of() : snap.mustSee(),
                    mergedRawInput,
                    session.getPlanMode()
            );
            executeFullInternal(session.getUserId(), taskId, form, pref);
        } catch (Exception e) {
            log.error("resume clarify failed {}", taskId, e);
            markFailed(taskId, e.getMessage());
            hub.failed(taskId, "规划失败：" + e.getMessage());
        }
    }

    private void executeFullInternal(Long userId, String taskId, CreateTripForm form, TravelPreference preference) {
        Map<String, Object> input = new HashMap<>();
        input.put(TripStateKeys.TASK_ID, taskId);
        input.put(TripStateKeys.USER_ID, userId);
        input.put(TripStateKeys.RAW_INPUT, form.naturalLanguage());
        input.put(TripStateKeys.FORM, form);
        input.put(TripStateKeys.PREFERENCE, preference == null ? TravelPreference.defaults() : preference);
        input.put(TripStateKeys.PLAN_MODE, form.planMode() == null ? "MULTI" : form.planMode().toUpperCase());
        input.put(TripStateKeys.REVISION_ROUND, 0);
        try {
            OverAllState state;
            if ("SINGLE".equalsIgnoreCase(form.planMode())) {
                state = baseline.run(new OverAllState(input));
            } else {
                state = graphs.fullPlan().invoke(input).orElseThrow();
            }
            handleClarify(taskId, state);
        } catch (Exception e) {
            log.error("plan failed {}", taskId, e);
            markFailed(taskId, e.getMessage());
            hub.failed(taskId, "规划失败：" + e.getMessage());
        }
    }

    @Async("tripExecutor")
    public void runPatch(String taskId, String instruction) {
        try {
            TripTaskSession session = must(taskId);
            TripPlanVersion latest = versionMapper.selectOne(new LambdaQueryWrapper<TripPlanVersion>()
                    .eq(TripPlanVersion::getTaskId, taskId)
                    .eq(TripPlanVersion::getVersionNo, session.getLatestVersion()));
            if (latest == null) {
                markFailed(taskId, "尚无行程可微调");
                hub.failed(taskId, "尚无行程可微调");
                return;
            }
            ItineraryItem.Draft existing = Jsons.fromJson(latest.getItineraryJson(), ItineraryItem.Draft.class);
            SessionSnapshot snap = parseSnapshot(session.getPreferenceSnapshot());
            TravelPreference pref = snap.toPreference();

            int resolvedDays = session.getDays() != null && session.getDays() > 0
                    ? session.getDays()
                    : (existing != null && existing.days() != null && !existing.days().isEmpty() ? existing.days().size() : 1);
            String resolvedPace = snap.pace() != null && !snap.pace().isBlank()
                    ? snap.pace() : inferPaceFromRaw(session.getRawInput(), pref.pace());
            String resolvedLodging = session.getLodging() != null && !session.getLodging().isBlank()
                    ? session.getLodging() : pref.lodgingTier();
            String resolvedTransport = session.getTransport() != null && !session.getTransport().isBlank()
                    ? session.getTransport() : "公共交通";

            Map<String, Object> input = new HashMap<>();
            input.put(TripStateKeys.TASK_ID, taskId);
            input.put(TripStateKeys.USER_ID, session.getUserId());
            input.put(TripStateKeys.PATCH, instruction);
            input.put(TripStateKeys.RAW_INPUT, instruction);
            input.put(TripStateKeys.EXISTING_ITINERARY, existing);
            CreateTripForm form = new CreateTripForm(
                    session.getDestination(),
                    session.getStartDate() == null ? null : session.getStartDate().toString(),
                    session.getEndDate() == null ? null : session.getEndDate().toString(),
                    resolvedDays,
                    session.getBudgetLimit(),
                    pref.companions(),
                    resolvedPace,
                    resolvedLodging,
                    pref.diet(),
                    resolvedTransport,
                    snap.mustSee() == null ? List.of() : snap.mustSee(),
                    instruction,
                    "MULTI"
            );
            input.put(TripStateKeys.FORM, form);
            input.put(TripStateKeys.TRIP_REQUEST, new TripRequest(
                    session.getDestination(),
                    session.getStartDate() == null ? null : session.getStartDate().toString(),
                    session.getEndDate() == null ? null : session.getEndDate().toString(),
                    resolvedDays,
                    session.getBudgetLimit(),
                    pref.companions(),
                    resolvedPace,
                    resolvedLodging,
                    pref.diet(),
                    resolvedTransport,
                    snap.mustSee() == null ? List.of() : snap.mustSee(),
                    snap.avoid() == null ? List.of() : snap.avoid(),
                    true,
                    List.of(),
                    List.of()
            ));
            input.put(TripStateKeys.PREFERENCE, pref);
            graphs.localPatch().invoke(input);
        } catch (Exception e) {
            log.error("patch failed {}", taskId, e);
            markFailed(taskId, e.getMessage());
            hub.failed(taskId, "微调失败：" + e.getMessage());
        }
    }

    /**
     * 原子条件删除：仅当任务不处于 PLANNING 状态时才允许删除，消除先查后删 TOCTOU 竞态。
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteTask(String taskId) {
        int deleted = sessionMapper.delete(new LambdaQueryWrapper<TripTaskSession>()
                .eq(TripTaskSession::getTaskId, taskId)
                .ne(TripTaskSession::getStatus, "PLANNING"));
        if (deleted == 0) {
            throw new BizException(409, "任务正在编排中或已不存在，暂不可删除");
        }
        itemMapper.delete(new LambdaQueryWrapper<TripDayItem>().eq(TripDayItem::getTaskId, taskId));
        versionMapper.delete(new LambdaQueryWrapper<TripPlanVersion>().eq(TripPlanVersion::getTaskId, taskId));
        traceMapper.delete(new LambdaQueryWrapper<AiAgentTrace>().eq(AiAgentTrace::getTaskId, taskId));
        hub.clearTask(taskId);
    }

    public SessionSnapshot parseSnapshot(String json) {
        if (json == null || json.isBlank()) {
            TravelPreference d = TravelPreference.defaults();
            return new SessionSnapshot(d.companions(), d.pace(), d.lodgingTier(), d.diet(), d.interests(),
                    List.of(), List.of(), null, null, null, null);
        }
        try {
            SessionSnapshot snap = Jsons.fromJson(json, SessionSnapshot.class);
            if (snap != null) {
                return snap;
            }
        } catch (Exception e) {
            log.warn("parse session snapshot failed, using defaults: {}", e.getMessage());
        }
        TravelPreference d = TravelPreference.defaults();
        return new SessionSnapshot(d.companions(), d.pace(), d.lodgingTier(), d.diet(), d.interests(),
                List.of(), List.of(), null, null, null, null);
    }

    private String buildInitialSnapshot(CreateTripForm form, TravelPreference pref) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("companions", pref.companions());
        snap.put("pace", pref.pace());
        snap.put("lodgingTier", pref.lodgingTier());
        snap.put("diet", pref.diet());
        snap.put("interests", pref.interests() == null ? List.of() : pref.interests());
        snap.put("mustSee", form.mustSee() == null ? List.of() : form.mustSee());
        snap.put("avoid", List.of());
        // 仅记录用户在表单中真正显式填写的覆盖值，未填项保持 null，避免澄清续跑时覆盖自然语言约束
        snap.put("explicitCompanions", nonBlankOrNull(form.companions()));
        snap.put("explicitPace", nonBlankOrNull(form.pace()));
        snap.put("explicitLodgingTier", nonBlankOrNull(form.lodgingTier()));
        snap.put("explicitDiet", nonBlankOrNull(form.diet()));
        return Jsons.toJson(snap);
    }

    private String nonBlankOrNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private String inferPaceFromRaw(String rawInput, String defaultPace) {
        if (rawInput != null) {
            if (rawInput.contains("慢节奏") || rawInput.contains("不要太累") || rawInput.contains("轻松")
                    || rawInput.contains("老人") || rawInput.contains("孩子") || rawInput.contains("儿童") || rawInput.contains("亲子")) {
                return "慢节奏";
            }
            if (rawInput.contains("紧凑") || rawInput.contains("特种兵")) {
                return "紧凑";
            }
        }
        return defaultPace;
    }

    private void handleClarify(String taskId, OverAllState state) {
        if (!"clarify".equals(state.str(TripStateKeys.ROUTE))) {
            return;
        }
        TripRequest req = state.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElse(null);
        List<String> questions = req == null || req.clarificationQuestions() == null
                ? List.of("请补充目的地与游玩天数") : req.clarificationQuestions();
        sessionMapper.update(null, new LambdaUpdateWrapper<TripTaskSession>()
                .eq(TripTaskSession::getTaskId, taskId)
                .set(TripTaskSession::getStatus, "CLARIFY")
                .set(TripTaskSession::getClarifyJson, Jsons.toJson(questions))
                .set(TripTaskSession::getUpdatedAt, LocalDateTime.now()));
        hub.clarify(taskId, questions);
    }

    private void markFailed(String taskId, String message) {
        try {
            sessionMapper.update(null, new LambdaUpdateWrapper<TripTaskSession>()
                    .eq(TripTaskSession::getTaskId, taskId)
                    .set(TripTaskSession::getStatus, "FAILED")
                    .set(TripTaskSession::getClarifyJson, Jsons.toJson(Map.of("error", message == null ? "failed" : message)))
                    .set(TripTaskSession::getUpdatedAt, LocalDateTime.now()));
        } catch (Exception ex) {
            log.error("markFailed db update error for {}: {}", taskId, ex.getMessage());
        }
    }

    private LocalDate parseDateOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (Exception e) {
            return null;
        }
    }

    public TripTaskSession must(String taskId) {
        TripTaskSession session = sessionMapper.selectOne(new LambdaQueryWrapper<TripTaskSession>()
                .eq(TripTaskSession::getTaskId, taskId));
        if (session == null) {
            throw new BizException(404, "任务不存在");
        }
        return session;
    }

    public List<TripTaskSession> mine(Long userId) {
        return sessionMapper.selectList(new LambdaQueryWrapper<TripTaskSession>()
                .eq(TripTaskSession::getUserId, userId)
                .orderByDesc(TripTaskSession::getCreatedAt));
    }

    public List<TripPlanVersion> versions(String taskId) {
        return versionMapper.selectList(new LambdaQueryWrapper<TripPlanVersion>()
                .eq(TripPlanVersion::getTaskId, taskId)
                .orderByAsc(TripPlanVersion::getVersionNo));
    }

    public List<TripDayItem> items(String taskId, Integer version) {
        return itemMapper.selectList(new LambdaQueryWrapper<TripDayItem>()
                .eq(TripDayItem::getTaskId, taskId)
                .eq(TripDayItem::getVersionNo, version)
                .orderByAsc(TripDayItem::getDayIndex)
                .orderByAsc(TripDayItem::getSeq));
    }
}
