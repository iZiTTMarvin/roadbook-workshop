package com.nmu.tripassistant.agent.node;

import com.nmu.tripassistant.agent.dto.BudgetBreakdown;
import com.nmu.tripassistant.agent.dto.ItineraryItem;
import com.nmu.tripassistant.agent.dto.PackingList;
import com.nmu.tripassistant.agent.dto.TripRequest;
import com.nmu.tripassistant.agent.dto.WeatherDay;
import com.nmu.tripassistant.agent.graph.OverAllState;
import com.nmu.tripassistant.agent.graph.TripStateKeys;
import com.nmu.tripassistant.agent.trace.AgentTraceService;
import com.nmu.tripassistant.ws.TripProgressHub;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class BudgetNode {

    private final TripProgressHub hub;
    private final AgentTraceService traces;

    public BudgetNode(TripProgressHub hub, AgentTraceService traces) {
        this.hub = hub;
        this.traces = traces;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> apply(OverAllState state) {
        String taskId = state.str(TripStateKeys.TASK_ID);
        hub.started(taskId, "BudgetAccountant", "核算分档预算并生成行前清单");
        long t0 = System.currentTimeMillis();
        ItineraryItem.Draft draft = state.value(TripStateKeys.ITINERARY, ItineraryItem.Draft.class).orElseThrow();
        TripRequest req = state.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElseThrow();
        List<WeatherDay> weather = (List<WeatherDay>) state.value(TripStateKeys.WEATHER).orElse(List.of());
        int round = state.intValue(TripStateKeys.REVISION_ROUND, 0);

        BigDecimal ticket = BigDecimal.ZERO;
        BigDecimal lodging = BigDecimal.ZERO;
        BigDecimal food = BigDecimal.ZERO;
        List<ItineraryItem.DayPlan> days = draft.days() == null ? List.of() : draft.days();
        for (ItineraryItem.DayPlan day : days) {
            if (day == null || day.items() == null) {
                continue;
            }
            for (ItineraryItem item : day.items()) {
                if (item == null) continue;
                BigDecimal cost = item.cost() == null ? BigDecimal.ZERO : item.cost();
                String itemType = item.type() == null ? "attraction" : item.type();
                switch (itemType) {
                    case "hotel" -> lodging = lodging.add(cost);
                    case "food" -> food = food.add(cost);
                    default -> ticket = ticket.add(cost);
                }
            }
        }
        long perDayTransport = estimateTransportPerDay(req.transport());
        BigDecimal transport = BigDecimal.valueOf(perDayTransport * days.size());
        BigDecimal total = ticket.add(lodging).add(food).add(transport);
        BigDecimal limit = req.budgetLimit();
        boolean over = limit != null && total.compareTo(limit) > 0;
        String comment;
        if (!over) {
            comment = "预算可控，符合出行约束";
        } else if (round >= 2) {
            comment = "已尝试多轮降档，仍超出硬预算 ¥" + limit.intValue() + "，建议放宽预算或缩短天数";
        } else {
            comment = "超出硬预算 ¥" + limit.intValue() + "，将由审查代理触发降档重排";
        }
        BudgetBreakdown budget = new BudgetBreakdown(
                ticket, transport, lodging, food, total, limit, over, comment
        );

        boolean rainy = weather.stream().anyMatch(WeatherDay::rainy);
        List<String> clothes = new ArrayList<>(List.of("舒适步行鞋", "透气温差外套"));
        if (rainy) {
            clothes.add("折叠晴雨伞");
            clothes.add("防雨鞋套/防水袋");
        }
        List<String> docs = new ArrayList<>(List.of("身份证", "手机与充电宝", "景区/酒店预约截图"));
        if (req.transport() != null && req.transport().contains("自驾")) {
            docs.add("驾驶证与行驶证");
        }
        List<String> extras = new ArrayList<>(List.of("常用应急药", "保温水杯"));
        if (req.diet() != null && !req.diet().isBlank() && !req.diet().contains("无忌口")) {
            extras.add("饮食忌口提示卡（" + req.diet() + "）");
        }
        if (req.companions() != null && (req.companions().contains("老人") || req.companions().contains("亲子"))) {
            extras.add("便携折叠凳/湿巾");
        }
        PackingList packing = new PackingList(clothes, docs, extras);

        traces.agent(taskId, "BudgetAccountant", "total=" + total,
                (int) (System.currentTimeMillis() - t0), "ok", over ? "over" : "ok");
        hub.finished(taskId, "BudgetAccountant", "合计 ¥" + total.intValue() + (over ? "（超预算）" : ""));
        return Map.of(TripStateKeys.BUDGET, budget, TripStateKeys.PACKING, packing);
    }

    private long estimateTransportPerDay(String transport) {
        if (transport == null) {
            return 60L;
        }
        if (transport.contains("自驾") || transport.contains("打车")) {
            return 140L;
        }
        if (transport.contains("高铁")) {
            return 90L;
        }
        return 60L;
    }
}
