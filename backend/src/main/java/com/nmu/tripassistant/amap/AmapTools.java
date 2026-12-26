package com.nmu.tripassistant.amap;

import com.nmu.tripassistant.agent.dto.PoiCandidate;
import com.nmu.tripassistant.agent.dto.WeatherDay;
import com.nmu.tripassistant.agent.trace.AgentTraceService;
import com.nmu.tripassistant.ws.TripProgressHub;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 面向多智能体节点的受控高德工具门面：统一记录 WebSocket 进度与 Trace。
 */
@Component
public class AmapTools {

    private final AmapFacade amap;
    private final AgentTraceService traces;
    private final TripProgressHub hub;

    public AmapTools(AmapFacade amap, AgentTraceService traces, TripProgressHub hub) {
        this.amap = amap;
        this.traces = traces;
        this.hub = hub;
    }

    public List<PoiCandidate> searchPoi(String city, String keyword, String type, String taskId) {
        String kw = keyword == null ? "" : keyword.trim();
        String c = city == null ? "" : city.trim();
        String label = (!c.isEmpty() && kw.startsWith(c)) ? kw : (c + " " + kw).trim();
        hub.tool(taskId, "GeoWeatherCollector", "searchPoi", label);
        long t0 = System.currentTimeMillis();
        List<PoiCandidate> result = amap.searchPoi(city, keyword, type);
        int latency = (int) (System.currentTimeMillis() - t0);
        traces.tool(taskId, "GeoWeatherCollector", "searchPoi",
                city + "/" + keyword + "/" + type, latency,
                "ok", "hits=" + result.size() + (amap.mockMode() ? ",mock" : ",live"));
        hub.toolDone(taskId, "GeoWeatherCollector", "searchPoi", "命中 " + result.size() + " 条候选", Map.of(
                "params", label,
                "latencyMs", latency,
                "hits", result.size(),
                "source", amap.mockMode() ? "精选库/Mock" : "高德实况"
        ));
        return result;
    }

    public List<WeatherDay> weather(String city, int days, String taskId) {
        hub.tool(taskId, "GeoWeatherCollector", "weather", city);
        long t0 = System.currentTimeMillis();
        List<WeatherDay> result = amap.weather(city, days);
        int latency = (int) (System.currentTimeMillis() - t0);
        traces.tool(taskId, "GeoWeatherCollector", "weather", city,
                latency, "ok",
                "days=" + result.size() + (amap.mockMode() ? ",mock" : ",live"));
        String summary = result.stream()
                .map(w -> "第" + (result.indexOf(w) + 1) + "天" + w.weather())
                .reduce((a, b) -> a + " · " + b)
                .orElse("无天气数据");
        hub.toolDone(taskId, "GeoWeatherCollector", "weather", summary, Map.of(
                "params", city == null ? "" : city,
                "latencyMs", latency,
                "days", result.size(),
                "source", amap.mockMode() ? "内置气象" : "高德实况"
        ));
        return result;
    }

    public AmapClient.RouteResult direction(double originLng, double originLat, double destLng, double destLat, String taskId) {
        String coords = originLng + "," + originLat;
        hub.tool(taskId, "ItineraryPlanner", "direction", coords);
        long t0 = System.currentTimeMillis();
        AmapClient.RouteResult result = amap.direction(originLng, originLat, destLng, destLat);
        int latency = (int) (System.currentTimeMillis() - t0);
        traces.tool(taskId, "ItineraryPlanner", "direction",
                originLng + "," + originLat + "->" + destLng + "," + destLat,
                latency, "ok", result.distanceMeter() + "m");
        double km = Math.round(result.distanceMeter() / 100.0) / 10.0;
        long minutes = Math.max(1, result.durationSec() / 60);
        hub.toolDone(taskId, "ItineraryPlanner", "direction",
                "接驳约 " + km + " km · " + minutes + " 分钟", Map.of(
                        "params", String.format("%.4f,%.4f → %.4f,%.4f", originLng, originLat, destLng, destLat),
                        "latencyMs", latency,
                        "distanceMeter", result.distanceMeter()
                ));
        return result;
    }
}
