package com.nmu.tripassistant.agent.node;

import com.nmu.tripassistant.agent.dto.ItineraryItem;
import com.nmu.tripassistant.agent.dto.PatchIntent;
import com.nmu.tripassistant.agent.dto.TripRequest;
import com.nmu.tripassistant.agent.graph.OverAllState;
import com.nmu.tripassistant.agent.graph.TripStateKeys;
import com.nmu.tripassistant.agent.llm.StructuredLlm;
import com.nmu.tripassistant.agent.trace.AgentTraceService;
import com.nmu.tripassistant.ws.TripProgressHub;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class LocalPatchNode {

    private static final Pattern DAY_CN_OR_NUM = Pattern.compile("第\\s*([一二两三四五六七八九十\\d]+)\\s*[天日]");
    private static final Pattern DAY_EN = Pattern.compile("(?i)\\bday\\s*(\\d+)");
    private static final Pattern BUDGET_NUM = Pattern.compile("(?:预算|压到|降到|控制在|不超过|上限|改成)\\s*(\\d{3,6})");
    private static final Pattern BUDGET_K = Pattern.compile("(?:预算|压到|降到|控制在|不超过|上限|改成)\\s*([一二两三四五六七八九十\\d])\\s*千");
    private static final Pattern REPLACE_PAIR = Pattern.compile("把([\\u4e00-\\u9fa5A-Za-z0-9]{2,12}?)(?:换成|改为|改成)([\\u4e00-\\u9fa5A-Za-z0-9]{2,12}?)(?=[，。,.!！?？\\s]|$)");
    private static final Pattern AVOID = Pattern.compile("(?:去掉|不要|换掉|避开|删掉|取消)([\\u4e00-\\u9fa5A-Za-z0-9]{2,12}?)(?=[，。,.!！?？\\s换加改]|$)");
    private static final Pattern ADD_POI = Pattern.compile("(?:加上|增加|想去|换成|安排去|改为去)([\\u4e00-\\u9fa5A-Za-z0-9]{2,12}?)(?=[，。,.!！?？\\s]|$)");

    // 仅精确过滤通用类别词，不误杀具体馆名（如「陕西历史博物馆」「浙江省博物馆」）
    private static final Set<String> EXACT_STOPWORDS = Set.of(
            "室内", "室内馆", "室内景点", "博物馆", "展馆", "美术馆",
            "预算", "酒店", "住宿", "景点", "便宜", "便宜点", "轻松", "慢节奏", "经济型", "舒适型", "豪华型"
    );

    private final StructuredLlm llm;
    private final TripProgressHub hub;
    private final AgentTraceService traces;

    public LocalPatchNode(StructuredLlm llm, TripProgressHub hub, AgentTraceService traces) {
        this.llm = llm;
        this.hub = hub;
        this.traces = traces;
    }

    public Map<String, Object> apply(OverAllState state) {
        String taskId = state.str(TripStateKeys.TASK_ID);
        hub.started(taskId, "LocalPatch", "定位受影响日程与增量约束，避免全量重写");
        long t0 = System.currentTimeMillis();
        String instruction = state.str(TripStateKeys.PATCH);
        String text = instruction == null ? "" : instruction.trim();
        ItineraryItem.Draft existing = state.value(TripStateKeys.EXISTING_ITINERARY, ItineraryItem.Draft.class).orElse(null);
        TripRequest req = state.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElseThrow();
        int maxDays = existing != null && existing.days() != null && !existing.days().isEmpty()
                ? existing.days().size()
                : Math.max(1, req.days() == null ? 1 : req.days());

        PatchIntent heuristicIntent = parseHeuristic(text, maxDays, req);
        PatchIntent finalIntent = heuristicIntent;
        Integer tokenUsage = null;

        if (llm.enabled()) {
            StructuredLlm.LlmResult<PatchIntent> llmRes = llm.generateWithUsage(PatchIntent.class,
                    "你是局部行程修订解析智能体。从用户微调指令中提取：\n"
                            + "affectedDays（受影响天数列表，1 到 " + maxDays + "）、constraintType（poi/weather/budget/pace/lodging）、"
                            + "preferIndoor（是否要求换成室内/博物馆/避雨）、newBudgetLimit（如调整了预算上限，正数）、"
                            + "newPace（慢节奏/适中/紧凑）、newLodgingTier（经济型/舒适型/豪华型）、"
                            + "addMustSee（新增必去景点名列表）、avoidNames（要求换掉/去掉的景点名列表）。",
                    "微调指令=" + text + "\n当前行程天数=" + maxDays + "\n原请求=" + req);
            tokenUsage = llmRes.totalTokens();
            if (llmRes.value() != null) {
                finalIntent = mergeIntent(heuristicIntent, llmRes.value(), maxDays, text);
            }
        }

        List<Integer> affected = sanitizeDays(finalIntent.affectedDays(), maxDays);
        if (affected.isEmpty()) {
            affected = allDays(maxDays);
        }
        finalIntent = new PatchIntent(
                affected,
                text,
                finalIntent.constraintType(),
                Boolean.TRUE.equals(finalIntent.preferIndoor()),
                finalIntent.newBudgetLimit(),
                finalIntent.newPace(),
                finalIntent.newLodgingTier(),
                finalIntent.addMustSee() == null ? List.of() : finalIntent.addMustSee(),
                finalIntent.avoidNames() == null ? List.of() : finalIntent.avoidNames()
        );

        TripRequest updatedReq = applyToRequest(req, finalIntent, maxDays);
        String msg = "重算第 " + affected + " 日" + summarizeConstraint(finalIntent);
        traces.agent(taskId, "LocalPatch", text, (int) (System.currentTimeMillis() - t0),
                tokenUsage, "ok", "days=" + affected + ",type=" + finalIntent.constraintType());
        hub.finished(taskId, "LocalPatch", msg);
        return Map.of(
                TripStateKeys.AFFECTED_DAYS, affected,
                TripStateKeys.PATCH_INTENT, finalIntent,
                TripStateKeys.TRIP_REQUEST, updatedReq,
                TripStateKeys.REVISION_ROUND, 0
        );
    }

    private PatchIntent parseHeuristic(String text, int maxDays, TripRequest req) {
        Set<Integer> days = new LinkedHashSet<>();
        Matcher cn = DAY_CN_OR_NUM.matcher(text);
        while (cn.find()) {
            Integer d = IntentRouterNode.parseChineseOrArabicNumber(cn.group(1));
            if (d != null && d >= 1 && d <= maxDays) {
                days.add(d);
            }
        }
        Matcher en = DAY_EN.matcher(text);
        while (en.find()) {
            int d = Integer.parseInt(en.group(1));
            if (d >= 1 && d <= maxDays) {
                days.add(d);
            }
        }
        if (text.contains("最后一天") || text.contains("末日")) {
            days.add(maxDays);
        }

        Set<String> avoid = new LinkedHashSet<>();
        Set<String> addMust = new LinkedHashSet<>();

        // 先匹配「把 A 换成 B」
        Matcher rp = REPLACE_PAIR.matcher(text);
        while (rp.find()) {
            String oldPoi = rp.group(1).trim();
            String newPoi = rp.group(2).trim();
            if (!isGenericStopword(oldPoi)) avoid.add(oldPoi);
            if (!isGenericStopword(newPoi)) addMust.add(newPoi);
        }
        Matcher am = AVOID.matcher(text);
        while (am.find()) {
            String token = am.group(1).trim();
            if (!isGenericStopword(token)) {
                avoid.add(token);
            }
        }
        Matcher pm = ADD_POI.matcher(text);
        while (pm.find()) {
            String token = pm.group(1).trim();
            if (!isGenericStopword(token) && !avoid.contains(token)) {
                addMust.add(token);
            }
        }

        // 仅当用户表达正向室内需求（而非「去掉XX博物馆」）时才置 preferIndoor=true
        boolean removedMuseumOnly = !avoid.isEmpty()
                && avoid.stream().anyMatch(a -> a.contains("博物馆") || a.contains("展馆"))
                && !text.contains("室内") && !text.contains("避雨") && !text.contains("下雨");
        boolean preferIndoor = !removedMuseumOnly && (text.contains("室内") || text.contains("避雨") || text.contains("下雨")
                || text.contains("换室内") || text.contains("换成博物馆") || text.contains("改去博物馆")
                || text.contains("室内馆") || text.contains("展馆"));

        BigDecimal newBudget = null;
        Matcher bm = BUDGET_NUM.matcher(text);
        if (bm.find()) {
            BigDecimal parsed = new BigDecimal(bm.group(1));
            if (parsed.compareTo(BigDecimal.ZERO) > 0) {
                newBudget = parsed;
            }
        }
        if (newBudget == null) {
            Matcher bk = BUDGET_K.matcher(text);
            if (bk.find()) {
                Integer k = IntentRouterNode.parseChineseOrArabicNumber(bk.group(1));
                if (k != null && k >= 1 && k <= 50) {
                    newBudget = BigDecimal.valueOf(k * 1000L);
                }
            }
        }
        if (newBudget == null && (text.contains("更便宜") || text.contains("省钱") || text.contains("降预算") || text.contains("太贵"))) {
            if (req.budgetLimit() != null) {
                newBudget = req.budgetLimit().multiply(new BigDecimal("0.8")).setScale(0, RoundingMode.DOWN);
            } else {
                newBudget = BigDecimal.valueOf(Math.max(800L, 600L * maxDays));
            }
        }

        String newPace = null;
        if (text.contains("慢节奏") || text.contains("慢一点") || text.contains("轻松") || text.contains("太累") || text.contains("少排")) {
            newPace = "慢节奏";
        } else if (text.contains("紧凑") || text.contains("多排") || text.contains("充实")) {
            newPace = "紧凑";
        }

        String newLodging = null;
        if (text.contains("经济") || text.contains("便宜") || text.contains("民宿") || text.contains("青旅") || text.contains("降档")) {
            newLodging = "经济型";
        } else if (text.contains("豪华") || text.contains("五星") || text.contains("升级酒店")) {
            newLodging = "豪华型";
        } else if (text.contains("舒适")) {
            newLodging = "舒适型";
        }

        String constraintType = "poi";
        if (preferIndoor) {
            constraintType = "weather";
        } else if (newBudget != null) {
            constraintType = "budget";
        } else if (newPace != null) {
            constraintType = "pace";
        } else if (newLodging != null) {
            constraintType = "lodging";
        }

        if (days.isEmpty()) {
            days.addAll(allDays(maxDays));
        }
        return new PatchIntent(new ArrayList<>(days), text, constraintType, preferIndoor,
                newBudget, newPace, newLodging, new ArrayList<>(addMust), new ArrayList<>(avoid));
    }

    private PatchIntent mergeIntent(PatchIntent base, PatchIntent extra, int maxDays, String text) {
        List<Integer> extraDays = sanitizeDays(extra.affectedDays(), maxDays);
        List<Integer> mergedDays = !extraDays.isEmpty() ? extraDays : base.affectedDays();
        Set<String> must = new LinkedHashSet<>();
        if (base.addMustSee() != null) must.addAll(base.addMustSee());
        if (extra.addMustSee() != null) extra.addMustSee().stream().filter(s -> s != null && !s.isBlank()).forEach(must::add);
        Set<String> avoid = new LinkedHashSet<>();
        if (base.avoidNames() != null) avoid.addAll(base.avoidNames());
        if (extra.avoidNames() != null) extra.avoidNames().stream().filter(s -> s != null && !s.isBlank()).forEach(avoid::add);

        BigDecimal extraBudget = extra.newBudgetLimit() != null && extra.newBudgetLimit().compareTo(BigDecimal.ZERO) > 0
                ? extra.newBudgetLimit() : null;
        return new PatchIntent(
                mergedDays,
                text,
                extra.constraintType() != null && !extra.constraintType().isBlank() ? extra.constraintType() : base.constraintType(),
                Boolean.TRUE.equals(base.preferIndoor()) || Boolean.TRUE.equals(extra.preferIndoor()),
                extraBudget != null ? extraBudget : base.newBudgetLimit(),
                extra.newPace() != null && !extra.newPace().isBlank() ? extra.newPace() : base.newPace(),
                extra.newLodgingTier() != null && !extra.newLodgingTier().isBlank() ? extra.newLodgingTier() : base.newLodgingTier(),
                new ArrayList<>(must),
                new ArrayList<>(avoid)
        );
    }

    private TripRequest applyToRequest(TripRequest req, PatchIntent patch, int maxDays) {
        Set<String> avoid = new LinkedHashSet<>();
        if (req.avoid() != null) avoid.addAll(req.avoid());
        if (patch.avoidNames() != null) avoid.addAll(patch.avoidNames());

        Set<String> must = new LinkedHashSet<>();
        if (req.mustSee() != null) must.addAll(req.mustSee());
        if (patch.addMustSee() != null) must.addAll(patch.addMustSee());
        must.removeIf(m -> avoid.stream().anyMatch(a -> a.contains(m) || m.contains(a)));

        return new TripRequest(
                req.destination(),
                req.startDate(),
                req.endDate(),
                maxDays,
                patch.newBudgetLimit() != null ? patch.newBudgetLimit() : req.budgetLimit(),
                req.companions(),
                patch.newPace() != null ? patch.newPace() : req.pace(),
                patch.newLodgingTier() != null ? patch.newLodgingTier() : req.lodgingTier(),
                req.diet(),
                req.transport(),
                new ArrayList<>(must),
                new ArrayList<>(avoid),
                true,
                List.of(),
                List.of()
        );
    }

    private List<Integer> sanitizeDays(List<Integer> raw, int maxDays) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return raw.stream()
                .filter(d -> d != null && d >= 1 && d <= maxDays)
                .distinct()
                .sorted()
                .toList();
    }

    private List<Integer> allDays(int maxDays) {
        List<Integer> list = new ArrayList<>();
        for (int i = 1; i <= maxDays; i++) {
            list.add(i);
        }
        return list;
    }

    private boolean isGenericStopword(String token) {
        if (token == null || token.isBlank()) return true;
        return EXACT_STOPWORDS.contains(token.trim());
    }

    private String summarizeConstraint(PatchIntent intent) {
        List<String> tags = new ArrayList<>();
        if (Boolean.TRUE.equals(intent.preferIndoor())) tags.add("优先室内馆");
        if (intent.newBudgetLimit() != null) tags.add("预算≤¥" + intent.newBudgetLimit().intValue());
        if (intent.newPace() != null) tags.add(intent.newPace());
        if (intent.newLodgingTier() != null) tags.add(intent.newLodgingTier());
        if (intent.addMustSee() != null && !intent.addMustSee().isEmpty()) tags.add("加入" + intent.addMustSee());
        if (intent.avoidNames() != null && !intent.avoidNames().isEmpty()) tags.add("移出" + intent.avoidNames());
        return tags.isEmpty() ? "" : "（" + String.join("、", tags) + "）";
    }
}
