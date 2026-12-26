package com.nmu.tripassistant.agent.node;

import com.nmu.tripassistant.agent.dto.Critique;
import com.nmu.tripassistant.agent.dto.ItineraryItem;
import com.nmu.tripassistant.agent.dto.PatchIntent;
import com.nmu.tripassistant.agent.dto.PoiCandidate;
import com.nmu.tripassistant.agent.dto.TripRequest;
import com.nmu.tripassistant.agent.dto.WeatherDay;
import com.nmu.tripassistant.agent.graph.OverAllState;
import com.nmu.tripassistant.agent.graph.TripStateKeys;
import com.nmu.tripassistant.agent.llm.StructuredLlm;
import com.nmu.tripassistant.agent.trace.AgentTraceService;
import com.nmu.tripassistant.amap.AmapClient;
import com.nmu.tripassistant.amap.AmapTools;
import com.nmu.tripassistant.guide.entity.PoiGuideFavorite;
import com.nmu.tripassistant.ws.TripProgressHub;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class PlannerNode {

    private static final String[] SLOTS = {"上午", "下午", "晚上"};

    private final AmapTools amapTools;
    private final StructuredLlm llm;
    private final TripProgressHub hub;
    private final AgentTraceService traces;

    public PlannerNode(AmapTools amapTools, StructuredLlm llm, TripProgressHub hub, AgentTraceService traces) {
        this.amapTools = amapTools;
        this.llm = llm;
        this.hub = hub;
        this.traces = traces;
    }

    public record LlmDayPick(int dayIndex, String theme, List<String> attractionIds, List<String> foodIds, String hotelId) {
    }

    public record LlmPlanSpec(String narrative, List<LlmDayPick> days) {
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> apply(OverAllState state) {
        String taskId = state.str(TripStateKeys.TASK_ID);
        int round = state.intValue(TripStateKeys.REVISION_ROUND, 0);
        hub.started(taskId, "ItineraryPlanner", round == 0 ? "按片区编排每日行程" : "按审查意见重排，第 " + round + " 轮");
        long t0 = System.currentTimeMillis();

        TripRequest req = state.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElseThrow();
        List<PoiCandidate> pois = (List<PoiCandidate>) state.value(TripStateKeys.POI_CANDIDATES).orElse(List.of());
        List<WeatherDay> weather = (List<WeatherDay>) state.value(TripStateKeys.WEATHER).orElse(List.of());
        List<PoiGuideFavorite> tips = (List<PoiGuideFavorite>) state.value(TripStateKeys.CITY_TIPS).orElse(List.of());
        Critique critique = state.value(TripStateKeys.CRITIQUE, Critique.class).orElse(null);
        List<Integer> affected = (List<Integer>) state.value(TripStateKeys.AFFECTED_DAYS).orElse(null);
        PatchIntent patchIntent = state.value(TripStateKeys.PATCH_INTENT, PatchIntent.class).orElse(null);
        ItineraryItem.Draft existing = state.value(TripStateKeys.EXISTING_ITINERARY, ItineraryItem.Draft.class).orElse(null);

        List<String> tipLines = tips.stream()
                .map(t -> (t.getTitle() != null && !t.getTitle().isBlank() ? t.getTitle() + "：" : "") + (t.getContent() == null ? "" : t.getContent()))
                .filter(s -> !s.isBlank())
                .distinct()
                .limit(6)
                .toList();

        Integer tokenUsage = null;
        boolean usedLlmPlan = false;
        ItineraryItem.Draft draft = null;
        if (llm.enabled() && !pois.isEmpty()) {
            StructuredLlm.LlmResult<LlmPlanSpec> llmRes = tryPlanWithLlm(req, pois, weather, tipLines, critique, affected, patchIntent, existing, round);
            tokenUsage = llmRes.totalTokens();
            if (llmRes.value() != null) {
                draft = materializeLlmPlan(taskId, req, pois, weather, tipLines, affected, existing, llmRes.value());
                usedLlmPlan = draft != null;
            }
        }
        if (draft == null) {
            draft = buildDeterministic(taskId, req, pois, weather, tipLines, critique, affected, patchIntent, existing, round);
        }

        traces.agent(taskId, "ItineraryPlanner", req.destination(),
                (int) (System.currentTimeMillis() - t0), tokenUsage, "ok",
                "days=" + draft.days().size() + ",round=" + round + (usedLlmPlan ? ",llm" : ",rule"));
        hub.finished(taskId, "ItineraryPlanner", "已生成 " + draft.days().size() + " 日路书" + (round > 0 ? "（第" + round + "轮修正）" : ""));
        return Map.of(TripStateKeys.ITINERARY, draft);
    }

    private StructuredLlm.LlmResult<LlmPlanSpec> tryPlanWithLlm(
            TripRequest req, List<PoiCandidate> pois, List<WeatherDay> weather, List<String> tipLines,
            Critique critique, List<Integer> affected, PatchIntent patch, ItineraryItem.Draft existing, int round) {
        StringBuilder poiSummary = new StringBuilder();
        for (PoiCandidate p : pois) {
            poiSummary.append(String.format("- id=%s | name=%s | type=%s | cost=%d | indoor=%s | lng=%s,lat=%s%n",
                    p.poiId(), p.name(), p.type(), p.cost() == null ? 0 : p.cost(), p.indoor(), p.lng(), p.lat()));
        }
        String system = "你是片区行程编排智能体。必须严格只从给定候选 POI 的 id 中选择景点、餐饮与酒店，禁止编造不存在的 id。"
                + "慢节奏每天最多 2 个景点，普通每天 2-3 个景点；雨天或要求室内日必须只选 indoor=true 的景点；"
                + "禁止跨天重复选择同一景点；禁止选择 avoid 列表中的景点；"
                + "每天餐饮选 1-2 个且跨天尽量不重复；最后一天返程 hotelId 必须为 null；"
                + "如果提供了 affectedDays，只编排这些天并避免与未受影响天景点重复。";
        String user = "需求=" + req
                + "\n天气=" + weather
                + "\n攻略贴士=" + tipLines
                + "\n受影响天=" + affected
                + "\n微调指令=" + patch
                + "\n审查反馈(round=" + round + ")=" + critique
                + "\n已有行程=" + (existing == null ? "无" : summarizeExisting(existing))
                + "\n候选POI:\n" + poiSummary;
        return llm.generateWithUsage(LlmPlanSpec.class, system, user);
    }

    private ItineraryItem.Draft materializeLlmPlan(
            String taskId, TripRequest req, List<PoiCandidate> pois, List<WeatherDay> weather, List<String> tipLines,
            List<Integer> affected, ItineraryItem.Draft existing, LlmPlanSpec spec) {
        if (spec.days() == null || spec.days().isEmpty()) {
            return null;
        }
        Map<String, PoiCandidate> byId = new LinkedHashMap<>();
        Map<String, PoiCandidate> byName = new LinkedHashMap<>();
        for (PoiCandidate p : pois) {
            if (p.poiId() != null) byId.put(p.poiId(), p);
            if (p.name() != null) byName.put(p.name(), p);
        }
        Set<String> avoidTokens = new HashSet<>();
        if (req.avoid() != null) avoidTokens.addAll(req.avoid());

        // 预加载未受影响天已用景点，确保 LLM 编排不跨天重复
        Set<String> usedAttrGlobal = new HashSet<>();
        if (existing != null && existing.days() != null && affected != null) {
            for (ItineraryItem.DayPlan d : existing.days()) {
                if (d != null && !affected.contains(d.dayIndex()) && d.items() != null) {
                    for (ItineraryItem it : d.items()) {
                        if (it != null && "attraction".equals(it.type())) {
                            addKey(usedAttrGlobal, it.poiId(), it.name());
                        }
                    }
                }
            }
        }

        int days = Math.max(1, req.days() == null ? 1 : req.days());
        LocalDate start = parseDate(req.startDate());
        Map<Integer, LlmDayPick> pickMap = new HashMap<>();
        for (LlmDayPick dp : spec.days()) {
            if (dp != null) {
                pickMap.put(dp.dayIndex(), dp);
            }
        }

        List<ItineraryItem.DayPlan> resultDays = new ArrayList<>();
        int totalMatchedAttractions = 0;
        for (int d = 1; d <= days; d++) {
            final int dayNo = d;
            if (existing != null && affected != null && !affected.contains(d)) {
                ItineraryItem.DayPlan kept = findDay(existing, dayNo);
                if (kept != null) {
                    resultDays.add(kept);
                    continue;
                }
            }
            LlmDayPick pick = pickMap.get(d);
            if (pick == null) {
                return null;
            }
            List<PoiCandidate> attrs = resolveCandidates(pick.attractionIds(), byId, byName, "attraction", avoidTokens, usedAttrGlobal);
            if (attrs.isEmpty()) {
                return null;
            }
            totalMatchedAttractions += attrs.size();
            List<PoiCandidate> foods = resolveCandidates(pick.foodIds(), byId, byName, "food", Set.of(), new HashSet<>());
            PoiCandidate hotel = null;
            if (d < days && pick.hotelId() != null && !pick.hotelId().isBlank()) {
                PoiCandidate candidateHotel = byId.getOrDefault(pick.hotelId(), byName.get(pick.hotelId()));
                if (candidateHotel != null && "hotel".equals(candidateHotel.type())) {
                    hotel = candidateHotel;
                }
            }
            WeatherDay w = d - 1 < weather.size() ? weather.get(d - 1) : null;
            List<ItineraryItem> items = assembleDayItems(taskId, attrs, foods, hotel);
            resultDays.add(new ItineraryItem.DayPlan(
                    d,
                    start.plusDays(d - 1L).toString(),
                    pick.theme() == null || pick.theme().isBlank() ? "片区精选串联" : pick.theme(),
                    w == null ? "晴" : w.weather(),
                    items
            ));
        }
        if (totalMatchedAttractions == 0) {
            return null;
        }
        String narrative = spec.narrative() == null || spec.narrative().isBlank()
                ? "基于多智能体 LLM 与高德 POI 锚定生成。" : spec.narrative();
        return new ItineraryItem.Draft(req.destination(), resultDays, narrative, tipLines);
    }

    private List<PoiCandidate> resolveCandidates(List<String> keys, Map<String, PoiCandidate> byId,
                                                 Map<String, PoiCandidate> byName, String expectedType,
                                                 Set<String> avoidTokens, Set<String> usedGlobal) {
        if (keys == null) {
            return List.of();
        }
        List<PoiCandidate> out = new ArrayList<>();
        for (String k : keys) {
            if (k == null || k.isBlank()) continue;
            PoiCandidate c = byId.getOrDefault(k, byName.get(k));
            if (c == null) continue;
            if (expectedType != null && !expectedType.equals(c.type())) continue;
            if (isAvoided(c, avoidTokens)) continue;
            if (containsKey(usedGlobal, c.poiId(), c.name())) continue;
            addKey(usedGlobal, c.poiId(), c.name());
            out.add(c);
        }
        return out;
    }

    private ItineraryItem.Draft buildDeterministic(
            String taskId, TripRequest req, List<PoiCandidate> pois, List<WeatherDay> weather, List<String> tipLines,
            Critique critique, List<Integer> affected, PatchIntent patchIntent, ItineraryItem.Draft existing, int round) {
        int days = Math.max(1, req.days() == null ? 1 : req.days());
        boolean slow = isSlowPace(req.pace());
        // 仅由 Critic 的超预算判定触发省钱模式；仅调整预算上限（尤其调高预算）不应无条件压低住宿与景点品质
        boolean reduceBudget = critique != null && critique.needReduceBudget();
        int baseAttrPerDay = slow ? 2 : 3;
        if (reduceBudget && round >= 2) {
            baseAttrPerDay = Math.min(baseAttrPerDay, 2);
        }

        // 收集未受影响天已使用的景点和餐饮，彻底杜绝局部微调时第 N 天复制第 1 天景点
        Set<String> usedAttrKeys = new HashSet<>();
        Set<String> usedFoodKeys = new HashSet<>();
        Map<Integer, Set<String>> previousAffectedDayAttrs = new HashMap<>();
        if (existing != null && existing.days() != null) {
            for (ItineraryItem.DayPlan day : existing.days()) {
                if (day == null || day.items() == null) continue;
                boolean isAffected = affected == null || affected.contains(day.dayIndex());
                for (ItineraryItem it : day.items()) {
                    if (it == null) continue;
                    if ("attraction".equals(it.type())) {
                        if (!isAffected) {
                            addKey(usedAttrKeys, it.poiId(), it.name());
                        } else {
                            Set<String> set = previousAffectedDayAttrs.computeIfAbsent(day.dayIndex(), k -> new HashSet<>());
                            addKey(set, it.poiId(), it.name());
                        }
                    } else if ("food".equals(it.type()) && !isAffected) {
                        addKey(usedFoodKeys, it.poiId(), it.name());
                    }
                }
            }
        }

        Set<String> avoidTokens = new HashSet<>();
        if (req.avoid() != null) avoidTokens.addAll(req.avoid());
        if (patchIntent != null && patchIntent.avoidNames() != null) avoidTokens.addAll(patchIntent.avoidNames());
        if (critique != null && critique.avoidPoiNames() != null) avoidTokens.addAll(critique.avoidPoiNames());

        List<PoiCandidate> attractions = pois.stream()
                .filter(p -> "attraction".equals(p.type()))
                .filter(p -> !isAvoided(p, avoidTokens))
                .sorted(reduceBudget
                        ? Comparator.comparingInt((PoiCandidate p) -> p.cost() == null ? 0 : p.cost())
                        .thenComparing(p -> p.lng() == null ? BigDecimal.ZERO : p.lng())
                        : Comparator.comparing(p -> p.lng() == null ? BigDecimal.ZERO : p.lng()))
                .collect(Collectors.toList());

        List<PoiCandidate> foods = pois.stream()
                .filter(p -> "food".equals(p.type()))
                .sorted(reduceBudget
                        ? Comparator.comparingInt(p -> p.cost() == null ? 0 : p.cost())
                        : Comparator.comparing(p -> p.name() == null ? "" : p.name()))
                .toList();

        List<PoiCandidate> hotels = pois.stream()
                .filter(p -> "hotel".equals(p.type()))
                .toList();

        Map<Integer, List<PoiCandidate>> assignedMustSee = assignMustSeeToDays(
                req.mustSee(), attractions, days, weather, affected, patchIntent, critique, usedAttrKeys);

        List<ItineraryItem.DayPlan> dayPlans = new ArrayList<>();
        LocalDate start = parseDate(req.startDate());
        int foodCursor = 0;

        for (int d = 1; d <= days; d++) {
            final int dayNo = d;
            if (existing != null && affected != null && !affected.contains(d)) {
                ItineraryItem.DayPlan kept = findDay(existing, dayNo);
                if (kept != null) {
                    // 若因局部微调引发全行程超预算重排，允许仅把锁住天的酒店降档，同时保留其景点与餐饮不动
                    if (reduceBudget && round >= 1 && d < days && !hotels.isEmpty()) {
                        dayPlans.add(downgradeHotelOnKeptDay(kept, hotels));
                    } else {
                        dayPlans.add(kept);
                    }
                    continue;
                }
            }
            WeatherDay w = d - 1 < weather.size() ? weather.get(d - 1) : null;
            boolean rainy = w != null && w.rainy();
            boolean needIndoor = rainy
                    || (patchIntent != null && Boolean.TRUE.equals(patchIntent.preferIndoor()))
                    || (critique != null && critique.needIndoorDays() != null && critique.needIndoorDays().contains(d));

            List<PoiCandidate> picked = new ArrayList<>();
            List<PoiCandidate> dayMust = assignedMustSee.getOrDefault(d, List.of());
            for (PoiCandidate m : dayMust) {
                if (picked.size() < baseAttrPerDay
                        && (!needIndoor || m.indoor())
                        && !containsKey(usedAttrKeys, m.poiId(), m.name())) {
                    picked.add(m);
                    addKey(usedAttrKeys, m.poiId(), m.name());
                }
            }

            Set<String> dayOldKeys = (patchIntent != null)
                    ? previousAffectedDayAttrs.getOrDefault(d, Set.of()) : Set.of();

            if (needIndoor) {
                fillAttractions(picked, baseAttrPerDay, attractions, true, usedAttrKeys, dayOldKeys, reduceBudget);
                if (picked.size() < baseAttrPerDay) {
                    fillAttractions(picked, baseAttrPerDay, attractions, true, usedAttrKeys, Set.of(), reduceBudget);
                }
                if (picked.isEmpty()) {
                    fillAttractions(picked, baseAttrPerDay, attractions, false, usedAttrKeys, dayOldKeys, reduceBudget);
                }
            } else {
                fillAttractions(picked, baseAttrPerDay, attractions, false, usedAttrKeys, dayOldKeys, reduceBudget);
                if (picked.size() < baseAttrPerDay) {
                    fillAttractions(picked, baseAttrPerDay, attractions, false, usedAttrKeys, Set.of(), reduceBudget);
                }
            }

            picked.sort(Comparator.comparing(p -> p.lng() == null ? BigDecimal.ZERO : p.lng()));

            List<PoiCandidate> dayFoods = new ArrayList<>();
            int mealsNeeded = Math.min(2, Math.max(1, picked.size()));
            for (int m = 0; m < mealsNeeded && !foods.isEmpty(); m++) {
                PoiCandidate chosen = pickFood(foods, usedFoodKeys, foodCursor++);
                if (chosen != null) {
                    dayFoods.add(chosen);
                    addKey(usedFoodKeys, chosen.poiId(), chosen.name());
                }
            }

            PoiCandidate hotel = null;
            if (d < days && !hotels.isEmpty()) {
                PoiCandidate ref = picked.isEmpty() ? null : picked.get(picked.size() - 1);
                hotel = selectHotel(hotels, req.lodgingTier(), reduceBudget, ref);
            }

            List<ItineraryItem> items = assembleDayItems(taskId, picked, dayFoods, hotel);
            String theme = buildDayTheme(needIndoor, rainy, slow, reduceBudget);
            dayPlans.add(new ItineraryItem.DayPlan(
                    d,
                    start.plusDays(d - 1L).toString(),
                    theme,
                    w == null ? "晴" : w.weather(),
                    items
            ));
        }

        StringBuilder narrative = new StringBuilder("按经度片区就近排程，减少跨城折返");
        if (reduceBudget) {
            narrative.append("；已按预算约束优先免费景点并下调住宿档次");
        }
        if (patchIntent != null) {
            narrative.append("；已保留未受影响日程，仅增量重算第 ").append(affected).append(" 日");
        }
        if (!tipLines.isEmpty()) {
            narrative.append("；已融合 ").append(tipLines.size()).append(" 条城市精选攻略");
        }
        narrative.append("。");
        return new ItineraryItem.Draft(req.destination(), dayPlans, narrative.toString(), tipLines);
    }

    private ItineraryItem.DayPlan downgradeHotelOnKeptDay(ItineraryItem.DayPlan kept, List<PoiCandidate> hotels) {
        PoiCandidate cheapest = hotels.stream()
                .min(Comparator.comparingInt(h -> h.cost() == null ? Integer.MAX_VALUE : h.cost()))
                .orElse(null);
        if (cheapest == null || kept.items() == null) {
            return kept;
        }
        List<ItineraryItem> updated = new ArrayList<>();
        for (ItineraryItem it : kept.items()) {
            if ("hotel".equals(it.type())) {
                updated.add(toItem(cheapest, "入住", null));
            } else {
                updated.add(it);
            }
        }
        return new ItineraryItem.DayPlan(kept.dayIndex(), kept.date(), kept.theme(), kept.weather(), updated);
    }

    private void fillAttractions(List<PoiCandidate> picked, int targetSize, List<PoiCandidate> pool,
                                 boolean indoorOnly, Set<String> usedAttrKeys, Set<String> dayOldKeys,
                                 boolean preferFree) {
        List<PoiCandidate> candidates = pool.stream()
                .filter(p -> !indoorOnly || p.indoor())
                .filter(p -> !containsKey(usedAttrKeys, p.poiId(), p.name()))
                .filter(p -> !containsKey(dayOldKeys, p.poiId(), p.name()))
                .filter(p -> picked.stream().noneMatch(x -> samePoi(x, p)))
                .toList();
        if (preferFree) {
            List<PoiCandidate> freeFirst = new ArrayList<>();
            candidates.stream().filter(p -> p.cost() == null || p.cost() == 0).forEach(freeFirst::add);
            candidates.stream().filter(p -> p.cost() != null && p.cost() > 0).forEach(freeFirst::add);
            candidates = freeFirst;
        }
        for (PoiCandidate c : candidates) {
            if (picked.size() >= targetSize) {
                break;
            }
            picked.add(c);
            addKey(usedAttrKeys, c.poiId(), c.name());
        }
    }

    private Map<Integer, List<PoiCandidate>> assignMustSeeToDays(
            List<String> mustSee, List<PoiCandidate> attractions, int days, List<WeatherDay> weather,
            List<Integer> affected, PatchIntent patchIntent, Critique critique, Set<String> usedAttrKeys) {
        Map<Integer, List<PoiCandidate>> map = new HashMap<>();
        if (mustSee == null || mustSee.isEmpty()) {
            return map;
        }
        List<Integer> targetDays = new ArrayList<>();
        for (int d = 1; d <= days; d++) {
            if (affected == null || affected.contains(d)) {
                targetDays.add(d);
            }
        }
        if (targetDays.isEmpty()) {
            return map;
        }
        // 维护已分配必去景点集合，避免「熊猫」与「大熊猫」重复匹配同一个 POI 到不同天
        Set<String> assignedKeys = new HashSet<>(usedAttrKeys);
        int cursor = 0;
        for (String token : mustSee) {
            if (token == null || token.isBlank()) continue;
            PoiCandidate match = attractions.stream()
                    .filter(p -> p.name().contains(token))
                    .filter(p -> !containsKey(assignedKeys, p.poiId(), p.name()))
                    .findFirst()
                    .orElse(null);
            if (match == null) continue;
            Integer chosenDay = null;
            for (int offset = 0; offset < targetDays.size(); offset++) {
                int candidateDay = targetDays.get((cursor + offset) % targetDays.size());
                WeatherDay w = candidateDay - 1 < weather.size() ? weather.get(candidateDay - 1) : null;
                boolean needIndoor = (w != null && w.rainy())
                        || (patchIntent != null && Boolean.TRUE.equals(patchIntent.preferIndoor()))
                        || (critique != null && critique.needIndoorDays() != null && critique.needIndoorDays().contains(candidateDay));
                if (!needIndoor || match.indoor()) {
                    chosenDay = candidateDay;
                    cursor = (cursor + offset + 1) % targetDays.size();
                    break;
                }
            }
            if (chosenDay != null) {
                map.computeIfAbsent(chosenDay, k -> new ArrayList<>()).add(match);
                addKey(assignedKeys, match.poiId(), match.name());
            }
        }
        return map;
    }

    private List<ItineraryItem> assembleDayItems(String taskId, List<PoiCandidate> picked,
                                                 List<PoiCandidate> dayFoods, PoiCandidate hotel) {
        List<ItineraryItem> items = new ArrayList<>();
        PoiCandidate prev = null;
        for (int i = 0; i < picked.size(); i++) {
            PoiCandidate a = picked.get(i);
            String polyline = null;
            if (prev != null && prev.lng() != null && prev.lat() != null && a.lng() != null && a.lat() != null) {
                AmapClient.RouteResult route = amapTools.direction(
                        prev.lng().doubleValue(), prev.lat().doubleValue(),
                        a.lng().doubleValue(), a.lat().doubleValue(), taskId);
                polyline = route.polyline();
            }
            items.add(toItem(a, SLOTS[Math.min(i, SLOTS.length - 1)], polyline));
            if (i == 0 && !dayFoods.isEmpty()) {
                items.add(toItem(dayFoods.get(0), "午餐", null));
            } else if (i == 1 && dayFoods.size() > 1) {
                items.add(toItem(dayFoods.get(1), "晚餐", null));
            }
            prev = a;
        }
        if (picked.size() == 1 && dayFoods.size() > 1) {
            items.add(toItem(dayFoods.get(1), "晚餐", null));
        }
        if (hotel != null) {
            items.add(toItem(hotel, "入住", null));
        }
        return items;
    }

    private PoiCandidate pickFood(List<PoiCandidate> foods, Set<String> usedFoodKeys, int cursor) {
        for (PoiCandidate f : foods) {
            if (!containsKey(usedFoodKeys, f.poiId(), f.name())) {
                return f;
            }
        }
        return foods.get(cursor % foods.size());
    }

    private PoiCandidate selectHotel(List<PoiCandidate> hotels, String tier, boolean reduceBudget, PoiCandidate ref) {
        if (reduceBudget || (tier != null && tier.contains("经济"))) {
            return hotels.stream()
                    .min(Comparator.comparingInt((PoiCandidate h) -> h.cost() == null ? Integer.MAX_VALUE : h.cost())
                            .thenComparingDouble(h -> distSq(h, ref)))
                    .orElse(hotels.get(0));
        }
        if (tier != null && tier.contains("豪华")) {
            return hotels.stream()
                    .max(Comparator.comparingInt(h -> h.cost() == null ? 0 : h.cost()))
                    .orElse(hotels.get(0));
        }
        List<PoiCandidate> midTier = hotels.stream()
                .filter(h -> (h.tip() != null && h.tip().contains("舒适"))
                        || (h.cost() != null && h.cost() >= 400 && h.cost() <= 850))
                .toList();
        List<PoiCandidate> pool = midTier.isEmpty() ? hotels : midTier;
        return pool.stream().min(Comparator.comparingDouble(h -> distSq(h, ref))).orElse(pool.get(0));
    }

    private double distSq(PoiCandidate h, PoiCandidate ref) {
        if (ref == null || ref.lng() == null || ref.lat() == null || h.lng() == null || h.lat() == null) {
            return 0;
        }
        double dx = h.lng().doubleValue() - ref.lng().doubleValue();
        double dy = h.lat().doubleValue() - ref.lat().doubleValue();
        return dx * dx + dy * dy;
    }

    private String buildDayTheme(boolean needIndoor, boolean rainy, boolean slow, boolean reduceBudget) {
        if (needIndoor) {
            return rainy ? "雨天室内展馆漫游" : "室内文化展馆精选";
        }
        if (reduceBudget) {
            return "高性价比轻游片区";
        }
        return slow ? "慢节奏片区游" : "经典片区串联";
    }

    private ItineraryItem toItem(PoiCandidate a, String slot, String polyline) {
        return new ItineraryItem(
                a.name(), a.type(), a.poiId(), a.lng(), a.lat(), slot,
                a.durationMin(), a.cost() == null ? BigDecimal.ZERO : BigDecimal.valueOf(a.cost()),
                a.tip(), polyline, a.indoor()
        );
    }

    private ItineraryItem.DayPlan findDay(ItineraryItem.Draft existing, int dayNo) {
        if (existing == null || existing.days() == null) {
            return null;
        }
        return existing.days().stream().filter(x -> x != null && x.dayIndex() == dayNo).findFirst().orElse(null);
    }

    private String summarizeExisting(ItineraryItem.Draft existing) {
        if (existing.days() == null) return "";
        return existing.days().stream()
                .filter(Objects::nonNull)
                .map(d -> "Day" + d.dayIndex() + ":" + (d.items() == null ? "" : d.items().stream().filter(Objects::nonNull).map(ItineraryItem::name).collect(Collectors.joining(","))))
                .collect(Collectors.joining(" | "));
    }

    private boolean isAvoided(PoiCandidate p, Set<String> avoidTokens) {
        if (avoidTokens.isEmpty()) return false;
        return avoidTokens.stream().anyMatch(tok -> tok != null && !tok.isBlank()
                && (p.name().contains(tok) || Objects.equals(p.poiId(), tok)));
    }

    private boolean samePoi(PoiCandidate a, PoiCandidate b) {
        return (a.poiId() != null && Objects.equals(a.poiId(), b.poiId())) || Objects.equals(a.name(), b.name());
    }

    private void addKey(Set<String> set, String poiId, String name) {
        if (poiId != null && !poiId.isBlank()) set.add(poiId);
        if (name != null && !name.isBlank()) set.add(name);
    }

    private boolean containsKey(Set<String> set, String poiId, String name) {
        return (poiId != null && set.contains(poiId)) || (name != null && set.contains(name));
    }

    public static boolean isSlowPace(String pace) {
        return pace != null && (pace.contains("慢") || pace.contains("老人") || pace.contains("儿童") || pace.contains("孩子") || pace.contains("亲子"));
    }

    private LocalDate parseDate(String s) {
        try {
            return s == null ? LocalDate.now().plusDays(7) : LocalDate.parse(s);
        } catch (Exception e) {
            return LocalDate.now().plusDays(7);
        }
    }
}
