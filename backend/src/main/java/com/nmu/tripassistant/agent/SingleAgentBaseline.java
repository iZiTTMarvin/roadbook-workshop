package com.nmu.tripassistant.agent;

import com.nmu.tripassistant.agent.dto.BudgetBreakdown;
import com.nmu.tripassistant.agent.dto.Critique;
import com.nmu.tripassistant.agent.dto.ItineraryItem;
import com.nmu.tripassistant.agent.dto.PackingList;
import com.nmu.tripassistant.agent.dto.TripRequest;
import com.nmu.tripassistant.agent.graph.OverAllState;
import com.nmu.tripassistant.agent.graph.TripStateKeys;
import com.nmu.tripassistant.agent.llm.StructuredLlm;
import com.nmu.tripassistant.agent.node.IntentRouterNode;
import com.nmu.tripassistant.agent.node.PersistNode;
import com.nmu.tripassistant.agent.trace.AgentTraceService;
import com.nmu.tripassistant.ws.TripProgressHub;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 单智能体基线：单次长提示词直接生成，不调用高德地理/天气/路径工具，不进行约束自反思回流。
 * 用于与多智能体 StateGraph 方案开展对照实验。
 */
@Component
public class SingleAgentBaseline {

    private final StructuredLlm llm;
    private final IntentRouterNode intent;
    private final PersistNode persist;
    private final TripProgressHub hub;
    private final AgentTraceService traces;

    public SingleAgentBaseline(StructuredLlm llm, IntentRouterNode intent, PersistNode persist,
                               TripProgressHub hub, AgentTraceService traces) {
        this.llm = llm;
        this.intent = intent;
        this.persist = persist;
        this.hub = hub;
        this.traces = traces;
    }

    public OverAllState run(OverAllState state) {
        String taskId = state.str(TripStateKeys.TASK_ID);
        Map<String, Object> parsed = intent.apply(state);
        parsed.forEach(state::put);
        if ("clarify".equals(state.str(TripStateKeys.ROUTE))) {
            return state;
        }

        hub.started(taskId, "SingleAgent", llm.enabled()
                ? "单智能体调用大模型一次生成（无地理工具、无自反思回流）"
                : "离线单智能体基线一次生成（无地理工具、无自反思回流）");
        long t0 = System.currentTimeMillis();
        TripRequest req = state.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElseThrow();

        ItineraryItem.Draft draft = null;
        Integer tokenUsage = null;
        boolean usedRealLlm = false;
        if (llm.enabled()) {
            StructuredLlm.LlmResult<ItineraryItem.Draft> res = llm.generateWithUsage(
                    ItineraryItem.Draft.class,
                    "你是通用旅行规划助手。请直接根据常识一次性生成每日行程草案（不调用外部地图工具）。"
                            + "不要编造高德 poiId，poiId、lng、lat、polyline 保持 null；"
                            + "每天给 2-3 个 attraction 项、1-2 个 food 项；除最后一天外每天安排 1 个 hotel 项（type=\"hotel\"，估算房价）。",
                    "用户需求=" + req + "\n原始输入=" + state.str(TripStateKeys.RAW_INPUT)
            );
            tokenUsage = res.totalTokens();
            if (res.value() != null && res.value().days() != null && !res.value().days().isEmpty()) {
                draft = normalizeSingleDraft(res.value(), req);
                usedRealLlm = true;
            }
        }
        if (draft == null) {
            draft = offlineBaselineDraft(req);
        }

        BudgetBreakdown budget = estimateBudget(draft, req);
        int attractions = countAttractions(draft);
        List<String> issues = new ArrayList<>();
        issues.add("单智能体基线未调用高德 POI/天气/路径工具，景点编码与经纬度均未回验（0/" + attractions + "）");
        if (budget.overBudget()) {
            issues.add("估算总费用 ¥" + budget.total().intValue() + " 超出预算上限 ¥" + budget.limit().intValue() + "，且无自反思回流机制");
        }

        state.put(TripStateKeys.ITINERARY, draft);
        state.put(TripStateKeys.BUDGET, budget);
        state.put(TripStateKeys.PACKING, new PackingList(List.of("舒适步行鞋", "常用衣物"), List.of("身份证", "充电线"), List.of("未接入天气预报，请临行前自查降雨")));
        state.put(TripStateKeys.CRITIQUE, new Critique(false, issues, List.of("单智能体模式不执行回流重排"), 0, attractions));

        traces.agent(taskId, "SingleAgent", req.destination(), (int) (System.currentTimeMillis() - t0),
                tokenUsage, "ok", usedRealLlm ? "no-tool,llm" : "no-tool,offline-baseline");
        hub.finished(taskId, "SingleAgent", usedRealLlm ? "大模型单次生成完成（无工具回验）" : "离线基线生成完成（无工具回验）");

        persist.apply(state);
        return state;
    }

    private ItineraryItem.Draft normalizeSingleDraft(ItineraryItem.Draft raw, TripRequest req) {
        LocalDate start = parseStart(req.startDate());
        List<ItineraryItem.DayPlan> cleanDays = new ArrayList<>();
        for (int i = 0; i < raw.days().size(); i++) {
            ItineraryItem.DayPlan d = raw.days().get(i);
            if (d == null) continue;
            int idx = d.dayIndex() > 0 ? d.dayIndex() : (cleanDays.size() + 1);
            List<ItineraryItem> cleanItems = new ArrayList<>();
            if (d.items() != null) {
                for (ItineraryItem it : d.items()) {
                    if (it == null) continue;
                    cleanItems.add(new ItineraryItem(
                            it.name() == null || it.name().isBlank() ? "未命名行程点" : it.name(),
                            it.type() == null || it.type().isBlank() ? "attraction" : it.type(),
                            null, null, null,
                            it.timeSlot() == null || it.timeSlot().isBlank() ? "白天" : it.timeSlot(),
                            it.durationMin() == null ? 120 : it.durationMin(),
                            it.cost() == null ? BigDecimal.valueOf(80) : it.cost(),
                            (it.notes() == null ? "" : it.notes() + "；") + "单智能体直出（未锚定高德POI）",
                            null, null
                    ));
                }
            }
            cleanDays.add(new ItineraryItem.DayPlan(
                    idx,
                    d.date() == null || d.date().isBlank() ? start.plusDays(idx - 1L).toString() : d.date(),
                    d.theme() == null || d.theme().isBlank() ? "单智能体印象行程" : d.theme(),
                    "未查询实时天气",
                    cleanItems
            ));
        }
        String narrative = raw.narrative() == null || raw.narrative().isBlank()
                ? "单次长提示词直接生成，未调用高德地理/天气工具，未执行约束自反思。" : raw.narrative();
        return new ItineraryItem.Draft(req.destination(), cleanDays, narrative, List.of());
    }

    private ItineraryItem.Draft offlineBaselineDraft(TripRequest req) {
        int days = Math.max(1, req.days() == null ? 1 : req.days());
        LocalDate start = parseStart(req.startDate());
        List<ItineraryItem.DayPlan> plans = new ArrayList<>();
        String[] templates = {"老城地标打卡", "网红街区漫步", "城市地标观景", "特色文创园区", "周边休闲游览"};
        for (int d = 1; d <= days; d++) {
            String anchor = (req.mustSee() != null && d - 1 < req.mustSee().size())
                    ? req.mustSee().get(d - 1)
                    : req.destination() + templates[(d - 1) % templates.length];
            List<ItineraryItem> items = new ArrayList<>();
            items.add(new ItineraryItem(anchor, "attraction", null, null, null, "上午", 150,
                    BigDecimal.valueOf(90), "离线单智能体模拟（未锚定 POI 与坐标）", null, null));
            items.add(new ItineraryItem(req.destination() + "特色商圈餐厅", "food", null, null, null, "午餐", 60,
                    BigDecimal.valueOf(110), "未核验真实门店", null, null));
            items.add(new ItineraryItem(req.destination() + "热门夜景街区" + d, "attraction", null, null, null, "下午", 120,
                    BigDecimal.valueOf(60), "离线单智能体模拟（未核验天气与开放状态）", null, null));
            if (d < days) {
                items.add(new ItineraryItem(req.destination() + "市中心精选酒店", "hotel", null, null, null, "入住", 0,
                        BigDecimal.valueOf(580), "未核验价格", null, null));
            }
            plans.add(new ItineraryItem.DayPlan(d, start.plusDays(d - 1L).toString(), "单智能体印象行程", "未查询", items));
        }
        return new ItineraryItem.Draft(req.destination(), plans,
                "离线单智能体基线（未配置 LLM Key，无地理工具调用、无坐标锚定、无约束自反思）。", List.of());
    }

    private BudgetBreakdown estimateBudget(ItineraryItem.Draft draft, TripRequest req) {
        BigDecimal ticket = BigDecimal.ZERO;
        BigDecimal food = BigDecimal.ZERO;
        BigDecimal lodging = BigDecimal.ZERO;
        int dayCount = draft.days() == null ? 0 : draft.days().size();
        for (ItineraryItem.DayPlan day : (draft.days() == null ? List.<ItineraryItem.DayPlan>of() : draft.days())) {
            if (day == null || day.items() == null) continue;
            for (ItineraryItem it : day.items()) {
                if (it == null) continue;
                BigDecimal c = it.cost() == null ? BigDecimal.ZERO : it.cost();
                switch (it.type() == null ? "attraction" : it.type()) {
                    case "hotel" -> lodging = lodging.add(c);
                    case "food" -> food = food.add(c);
                    default -> ticket = ticket.add(c);
                }
            }
        }
        // 若 LLM 单智能体直出漏排酒店项，按多日基准房价补齐住宿估算以保持对比实验口径公平
        if (dayCount > 1 && lodging.compareTo(BigDecimal.ZERO) == 0) {
            lodging = BigDecimal.valueOf(520L * (dayCount - 1));
        }
        BigDecimal transport = BigDecimal.valueOf(100L * Math.max(1, dayCount));
        BigDecimal total = ticket.add(transport).add(lodging).add(food);
        boolean over = req.budgetLimit() != null && total.compareTo(req.budgetLimit()) > 0;
        return new BudgetBreakdown(ticket, transport, lodging, food, total, req.budgetLimit(), over,
                "单智能体估算，未经高德工具与预算回流核验");
    }

    private LocalDate parseStart(String raw) {
        try {
            return raw == null ? LocalDate.now().plusDays(7) : LocalDate.parse(raw);
        } catch (Exception e) {
            return LocalDate.now().plusDays(7);
        }
    }

    private int countAttractions(ItineraryItem.Draft draft) {
        if (draft.days() == null) return 0;
        return draft.days().stream()
                .filter(d -> d != null && d.items() != null)
                .mapToInt(d -> (int) d.items().stream().filter(i -> i != null && "attraction".equals(i.type())).count())
                .sum();
    }
}
