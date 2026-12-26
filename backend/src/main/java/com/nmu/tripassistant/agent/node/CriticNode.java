package com.nmu.tripassistant.agent.node;

import com.nmu.tripassistant.agent.dto.BudgetBreakdown;
import com.nmu.tripassistant.agent.dto.Critique;
import com.nmu.tripassistant.agent.dto.ItineraryItem;
import com.nmu.tripassistant.agent.dto.PatchIntent;
import com.nmu.tripassistant.agent.dto.PoiCandidate;
import com.nmu.tripassistant.agent.dto.TripRequest;
import com.nmu.tripassistant.agent.dto.WeatherDay;
import com.nmu.tripassistant.agent.graph.OverAllState;
import com.nmu.tripassistant.agent.graph.TripStateKeys;
import com.nmu.tripassistant.agent.trace.AgentTraceService;
import com.nmu.tripassistant.ws.TripProgressHub;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class CriticNode {

    private final TripProgressHub hub;
    private final AgentTraceService traces;

    public CriticNode(TripProgressHub hub, AgentTraceService traces) {
        this.hub = hub;
        this.traces = traces;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> apply(OverAllState state) {
        String taskId = state.str(TripStateKeys.TASK_ID);
        hub.started(taskId, "Critic", "自反思：预算、天气、节奏、重复度与 POI 回验");
        long t0 = System.currentTimeMillis();
        ItineraryItem.Draft draft = state.value(TripStateKeys.ITINERARY, ItineraryItem.Draft.class).orElseThrow();
        BudgetBreakdown budget = state.value(TripStateKeys.BUDGET, BudgetBreakdown.class).orElseThrow();
        TripRequest req = state.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElseThrow();
        List<PoiCandidate> pois = (List<PoiCandidate>) state.value(TripStateKeys.POI_CANDIDATES).orElse(List.of());
        List<WeatherDay> weather = (List<WeatherDay>) state.value(TripStateKeys.WEATHER).orElse(List.of());
        List<Integer> affected = (List<Integer>) state.value(TripStateKeys.AFFECTED_DAYS).orElse(null);
        PatchIntent patchIntent = state.value(TripStateKeys.PATCH_INTENT, PatchIntent.class).orElse(null);
        int round = state.intValue(TripStateKeys.REVISION_ROUND, 0);

        Map<String, PoiCandidate> knownById = new HashMap<>();
        Map<String, PoiCandidate> knownByName = new HashMap<>();
        for (PoiCandidate p : pois) {
            if (p.poiId() != null && !p.poiId().isBlank()) {
                knownById.put(p.poiId(), p);
            }
            if (p.name() != null && !p.name().isBlank()) {
                knownByName.put(p.name(), p);
            }
        }

        List<String> issues = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        Set<Integer> needIndoorDays = new LinkedHashSet<>();
        Set<String> avoidPoiNames = new LinkedHashSet<>();
        Set<String> seenAttractions = new HashSet<>();
        int total = 0;
        int verified = 0;
        boolean slow = PlannerNode.isSlowPace(req.pace());
        List<ItineraryItem.DayPlan> days = draft.days() == null ? List.of() : draft.days();

        if (days.isEmpty()) {
            issues.add("未生成有效日程，请检查目的地或高德配置");
        }

        for (ItineraryItem.DayPlan day : days) {
            if (day == null) continue;
            int dayIdx = day.dayIndex();
            int attractions = 0;
            WeatherDay w = (dayIdx >= 1 && dayIdx - 1 < weather.size()) ? weather.get(dayIdx - 1) : null;
            boolean patchIndoorDay = patchIntent != null
                    && Boolean.TRUE.equals(patchIntent.preferIndoor())
                    && (affected == null || affected.contains(dayIdx));
            boolean expectIndoor = (w != null && w.rainy()) || patchIndoorDay;
            // 局部微调锁定未受影响日，慢节奏校验也只能约束本次受影响日，避免误报无法重算的锁定日
            boolean slowDay = slow && (patchIntent == null || affected == null || affected.contains(dayIdx));

            List<ItineraryItem> dayItems = day.items() == null ? List.of() : day.items();
            for (ItineraryItem item : dayItems) {
                if (item == null || !"attraction".equals(item.type())) {
                    continue;
                }
                attractions++;
                total++;
                PoiCandidate matched = lookup(item, knownById, knownByName);
                if (matched != null) {
                    verified++;
                } else {
                    issues.add("第" + dayIdx + "日「" + item.name() + "」未能用高德 POI 回验");
                    notes.add("替换未回验景点：" + item.name());
                    avoidPoiNames.add(item.name());
                }
                String uniqueKey = (item.poiId() != null && !item.poiId().isBlank()) ? item.poiId() : item.name();
                if (uniqueKey != null && !seenAttractions.add(uniqueKey)) {
                    issues.add("第" + dayIdx + "日出现跨天或当日重复景点「" + item.name() + "」");
                    notes.add("替换重复景点：" + item.name());
                }
                if (req.avoid() != null && item.name() != null
                        && req.avoid().stream().anyMatch(a -> a != null && !a.isBlank() && item.name().contains(a))) {
                    issues.add("第" + dayIdx + "日包含用户要求避开的景点「" + item.name() + "」");
                    avoidPoiNames.add(item.name());
                }
                if (expectIndoor && !isIndoorItem(item, matched)) {
                    String reason = patchIndoorDay ? "按微调要求应为室内馆" : "下雨日仍安排户外景点";
                    issues.add("第" + dayIdx + "日" + reason + "「" + item.name() + "」");
                    notes.add("第" + dayIdx + "日改排室内展馆");
                    needIndoorDays.add(dayIdx);
                    avoidPoiNames.add(item.name());
                }
            }
            if (attractions == 0) {
                issues.add("第" + dayIdx + "日未能检索到有效景点（当前城市可能需配置高德 Key）");
            }
            if (slowDay && attractions > 2) {
                issues.add("第" + dayIdx + "日景点数量为 " + attractions + "，超出慢节奏上限（2 个）");
                notes.add("精简第" + dayIdx + "日景点至 2 个以内");
            }
        }

        boolean needReduceBudget = budget.overBudget();
        if (needReduceBudget) {
            issues.add("总开销 ¥" + budget.total().intValue() + " 超过硬预算 ¥" + budget.limit().intValue());
            notes.add("降低住宿档次并优先免费景点");
        }

        boolean passed = issues.isEmpty();
        String route;
        int nextRound = round;
        if (passed) {
            route = "persist";
        } else if (round < 2 && total > 0) {
            route = "replan";
            nextRound = round + 1;
        } else {
            route = "persist";
        }

        Critique critique = new Critique(
                passed, issues, notes, verified, total,
                needReduceBudget, new ArrayList<>(needIndoorDays), new ArrayList<>(avoidPoiNames)
        );
        // 仅在真正触发重排回流时记 status="reject"，达上限放弃落库记 "warn"，保证回流统计精确
        String traceStatus = passed ? "ok" : ("replan".equals(route) ? "reject" : "warn");
        traces.agent(taskId, "Critic", String.join("; ", issues),
                (int) (System.currentTimeMillis() - t0), traceStatus,
                "round=" + round + ",route=" + route + ",verified=" + verified + "/" + total);
        String hubMsg = passed
                ? "质检通过（POI 回验 " + verified + "/" + total + "）"
                : ("replan".equals(route)
                ? "发现 " + issues.size() + " 项约束冲突，触发回流重排（第 " + nextRound + "/2 轮）"
                : "已达上限，带 " + issues.size() + " 项提示落库");
        hub.finished(taskId, "Critic", hubMsg, Map.of(
                "passed", passed,
                "route", route,
                "round", round,
                "verified", verified,
                "total", total
        ));
        return Map.of(
                TripStateKeys.CRITIQUE, critique,
                TripStateKeys.REVISION_ROUND, nextRound,
                TripStateKeys.ROUTE, route
        );
    }

    private PoiCandidate lookup(ItineraryItem item, Map<String, PoiCandidate> byId, Map<String, PoiCandidate> byName) {
        if (item.poiId() != null && byId.containsKey(item.poiId())) {
            return byId.get(item.poiId());
        }
        if (item.name() != null && byName.containsKey(item.name())) {
            return byName.get(item.name());
        }
        return null;
    }

    private boolean isIndoorItem(ItineraryItem item, PoiCandidate matched) {
        if (matched != null) {
            return matched.indoor();
        }
        if (item.indoor() != null) {
            return item.indoor();
        }
        String notes = item.notes();
        return notes != null && (notes.contains("室内") || notes.contains("雨天"));
    }
}
