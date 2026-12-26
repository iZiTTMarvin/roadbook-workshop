package com.nmu.tripassistant.agent.node;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.nmu.tripassistant.agent.dto.BudgetBreakdown;
import com.nmu.tripassistant.agent.dto.Critique;
import com.nmu.tripassistant.agent.dto.ItineraryItem;
import com.nmu.tripassistant.agent.dto.PackingList;
import com.nmu.tripassistant.agent.dto.TravelPreference;
import com.nmu.tripassistant.agent.dto.TripRequest;
import com.nmu.tripassistant.agent.graph.OverAllState;
import com.nmu.tripassistant.agent.graph.TripStateKeys;
import com.nmu.tripassistant.common.util.Jsons;
import com.nmu.tripassistant.trip.entity.TripDayItem;
import com.nmu.tripassistant.trip.entity.TripPlanVersion;
import com.nmu.tripassistant.trip.entity.TripTaskSession;
import com.nmu.tripassistant.trip.mapper.TripDayItemMapper;
import com.nmu.tripassistant.trip.mapper.TripPlanVersionMapper;
import com.nmu.tripassistant.trip.mapper.TripTaskSessionMapper;
import com.nmu.tripassistant.ws.TripProgressHub;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class PersistNode {

    private final TripTaskSessionMapper sessionMapper;
    private final TripPlanVersionMapper versionMapper;
    private final TripDayItemMapper itemMapper;
    private final TripProgressHub hub;

    public PersistNode(TripTaskSessionMapper sessionMapper,
                       TripPlanVersionMapper versionMapper,
                       TripDayItemMapper itemMapper,
                       TripProgressHub hub) {
        this.sessionMapper = sessionMapper;
        this.versionMapper = versionMapper;
        this.itemMapper = itemMapper;
        this.hub = hub;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> apply(OverAllState state) {
        String taskId = state.str(TripStateKeys.TASK_ID);
        hub.started(taskId, "Persist", "写入行程版本");
        ItineraryItem.Draft draft = state.value(TripStateKeys.ITINERARY, ItineraryItem.Draft.class).orElseThrow();
        BudgetBreakdown budget = state.value(TripStateKeys.BUDGET, BudgetBreakdown.class).orElse(null);
        PackingList packing = state.value(TripStateKeys.PACKING, PackingList.class).orElse(null);
        Critique critique = state.value(TripStateKeys.CRITIQUE, Critique.class).orElse(null);
        TripRequest req = state.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElse(null);
        TravelPreference pref = state.value(TripStateKeys.PREFERENCE, TravelPreference.class).orElse(null);

        TripTaskSession session = sessionMapper.selectOne(new LambdaQueryWrapper<TripTaskSession>()
                .eq(TripTaskSession::getTaskId, taskId));
        if (session == null) {
            throw new IllegalStateException("规划会话不存在: " + taskId);
        }
        int version = session.getLatestVersion() == null ? 1 : session.getLatestVersion() + 1;
        List<ItineraryItem.DayPlan> days = draft.days() == null ? List.of() : draft.days();
        String dest = draft.destination() != null && !draft.destination().isBlank()
                ? draft.destination() : (req != null ? req.destination() : session.getDestination());

        TripPlanVersion row = new TripPlanVersion();
        row.setTaskId(taskId);
        row.setVersionNo(version);
        row.setItineraryJson(Jsons.toJson(draft));
        row.setBudgetJson(budget == null ? null : Jsons.toJson(budget));
        row.setPackingJson(packing == null ? null : Jsons.toJson(packing));
        row.setCritiqueJson(critique == null ? null : Jsons.toJson(critique));
        row.setRevisionNotes(critique == null ? null : Jsons.toJson(critique.revisionNotes()));
        row.setSummary(trim((dest == null ? "" : dest) + " " + days.size() + "日行程 v" + version, 500));
        row.setCreatedAt(LocalDateTime.now());
        versionMapper.insert(row);

        int seq = 1;
        for (ItineraryItem.DayPlan day : days) {
            if (day == null || day.items() == null) continue;
            for (ItineraryItem item : day.items()) {
                if (item == null) continue;
                TripDayItem di = new TripDayItem();
                di.setTaskId(taskId);
                di.setVersionNo(version);
                di.setDayIndex(day.dayIndex());
                di.setSeq(seq++);
                di.setItemType(trim(item.type() == null || item.type().isBlank() ? "attraction" : item.type(), 24));
                String safeName = item.name() == null || item.name().isBlank() ? "未命名站点" : item.name();
                di.setName(trim(safeName, 128));
                di.setPoiId(trim(item.poiId(), 64));
                di.setLng(item.lng());
                di.setLat(item.lat());
                di.setTimeSlot(trim(item.timeSlot(), 24));
                di.setDurationMin(item.durationMin());
                di.setCost(item.cost());
                di.setNotes(trim(item.notes(), 500));
                di.setPolyline(item.polyline());
                itemMapper.insert(di);
            }
        }

        // 同步回写完整会话槽位与最新请求快照（兼容 TravelPreference 结构），保证多轮微调不丢 pace/mustSee/avoid
        String finalStatus = critique != null && !critique.passed() ? "WARN" : "READY";
        int finalDays = req != null && req.days() != null ? req.days() : days.size();
        LocalDate startDate = parseDateOrNull(req == null ? null : req.startDate());
        LocalDate endDate = parseDateOrNull(req == null ? null : req.endDate());
        String snapshotJson = buildSnapshotJson(req, pref);

        LambdaUpdateWrapper<TripTaskSession> update = new LambdaUpdateWrapper<TripTaskSession>()
                .eq(TripTaskSession::getId, session.getId())
                .set(TripTaskSession::getLatestVersion, version)
                .set(TripTaskSession::getDestination, trim(dest, 64))
                .set(TripTaskSession::getDays, finalDays)
                .set(TripTaskSession::getStatus, finalStatus)
                .set(TripTaskSession::getClarifyJson, null)
                .set(TripTaskSession::getUpdatedAt, LocalDateTime.now());
        if (startDate != null) update.set(TripTaskSession::getStartDate, startDate);
        if (endDate != null) update.set(TripTaskSession::getEndDate, endDate);
        if (req != null && req.budgetLimit() != null) update.set(TripTaskSession::getBudgetLimit, req.budgetLimit());
        if (req != null && req.lodgingTier() != null) update.set(TripTaskSession::getLodging, trim(req.lodgingTier(), 32));
        if (req != null && req.transport() != null) update.set(TripTaskSession::getTransport, trim(req.transport(), 32));
        if (snapshotJson != null) update.set(TripTaskSession::getPreferenceSnapshot, snapshotJson);
        sessionMapper.update(null, update);

        // 仅在数据库事务真正提交后再推送 plan.ready，避免前端立刻查库读到未提交旧版本
        int finalVersion = version;
        Runnable notify = () -> {
            hub.finished(taskId, "Persist", "版本 v" + finalVersion);
            hub.ready(taskId, "v" + finalVersion);
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    notify.run();
                }
            });
        } else {
            notify.run();
        }
        return Map.of("versionNo", version);
    }

    private String buildSnapshotJson(TripRequest req, TravelPreference pref) {
        if (req == null && pref == null) {
            return null;
        }
        TravelPreference base = pref == null ? TravelPreference.defaults() : pref;
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("companions", req != null && req.companions() != null ? req.companions() : base.companions());
        snap.put("pace", req != null && req.pace() != null ? req.pace() : base.pace());
        snap.put("lodgingTier", req != null && req.lodgingTier() != null ? req.lodgingTier() : base.lodgingTier());
        snap.put("diet", req != null && req.diet() != null ? req.diet() : base.diet());
        snap.put("interests", base.interests() == null ? List.of() : base.interests());
        snap.put("mustSee", req != null && req.mustSee() != null ? req.mustSee() : List.of());
        snap.put("avoid", req != null && req.avoid() != null ? req.avoid() : List.of());
        return Jsons.toJson(snap);
    }

    private LocalDate parseDateOrNull(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(s.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private String trim(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
