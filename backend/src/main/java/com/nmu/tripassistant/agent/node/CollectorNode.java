package com.nmu.tripassistant.agent.node;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.nmu.tripassistant.agent.dto.PatchIntent;
import com.nmu.tripassistant.agent.dto.PoiCandidate;
import com.nmu.tripassistant.agent.dto.TripRequest;
import com.nmu.tripassistant.agent.dto.WeatherDay;
import com.nmu.tripassistant.agent.graph.OverAllState;
import com.nmu.tripassistant.agent.graph.TripStateKeys;
import com.nmu.tripassistant.agent.trace.AgentTraceService;
import com.nmu.tripassistant.amap.AmapTools;
import com.nmu.tripassistant.guide.entity.PoiGuideFavorite;
import com.nmu.tripassistant.guide.mapper.PoiGuideFavoriteMapper;
import com.nmu.tripassistant.ws.TripProgressHub;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class CollectorNode {

    private final AmapTools amapTools;
    private final PoiGuideFavoriteMapper guideMapper;
    private final TripProgressHub hub;
    private final AgentTraceService traces;

    public CollectorNode(AmapTools amapTools, PoiGuideFavoriteMapper guideMapper,
                         TripProgressHub hub, AgentTraceService traces) {
        this.amapTools = amapTools;
        this.guideMapper = guideMapper;
        this.hub = hub;
        this.traces = traces;
    }

    public Map<String, Object> apply(OverAllState state) {
        String taskId = state.str(TripStateKeys.TASK_ID);
        TripRequest req = state.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElseThrow();
        PatchIntent patch = state.value(TripStateKeys.PATCH_INTENT, PatchIntent.class).orElse(null);
        hub.started(taskId, "GeoWeatherCollector", "检索高德 POI、天气预报与城市精选攻略");
        long t0 = System.currentTimeMillis();

        List<PoiCandidate> merged = new ArrayList<>();
        merged.addAll(amapTools.searchPoi(req.destination(), req.destination() + "景点", "attraction", taskId));
        merged.addAll(amapTools.searchPoi(req.destination(), "博物馆", "attraction", taskId));
        merged.addAll(amapTools.searchPoi(req.destination(), "美食", "food", taskId));
        merged.addAll(amapTools.searchPoi(req.destination(), lodgingKeyword(req.lodgingTier()), "hotel", taskId));
        if (req.lodgingTier() == null || !req.lodgingTier().contains("经济")) {
            merged.addAll(amapTools.searchPoi(req.destination(), "经济型酒店", "hotel", taskId));
        }
        if (req.mustSee() != null) {
            for (String must : req.mustSee()) {
                if (must != null && !must.isBlank()) {
                    merged.addAll(amapTools.searchPoi(req.destination(), must, "attraction", taskId));
                }
            }
        }
        if (patch != null && patch.addMustSee() != null) {
            for (String add : patch.addMustSee()) {
                if (add != null && !add.isBlank()) {
                    merged.addAll(amapTools.searchPoi(req.destination(), add, "attraction", taskId));
                }
            }
        }

        List<WeatherDay> weather = amapTools.weather(req.destination(), req.days() == null ? 3 : req.days(), taskId);
        List<PoiGuideFavorite> tips = guideMapper.selectList(new LambdaQueryWrapper<PoiGuideFavorite>()
                .eq(PoiGuideFavorite::getKind, "GUIDE")
                .eq(PoiGuideFavorite::getCity, req.destination()));

        List<PoiCandidate> unique = dedupeAndEnrichWithGuides(merged, tips);
        traces.agent(taskId, "GeoWeatherCollector", req.destination(),
                (int) (System.currentTimeMillis() - t0), "ok",
                "poi=" + unique.size() + ",weather=" + weather.size() + ",tips=" + tips.size());
        hub.finished(taskId, "GeoWeatherCollector", "候选 " + unique.size() + " 条 · 攻略 " + tips.size() + " 条");
        return Map.of(
                TripStateKeys.POI_CANDIDATES, unique,
                TripStateKeys.WEATHER, weather,
                TripStateKeys.CITY_TIPS, tips
        );
    }

    /**
     * 先按 poiId 与标准化名称对高德/Mock 候选去重；再融合城市攻略库：
     * 若攻略对应景点已存在于高德候选中，仅追加贴士文案而不新增 0 元假 ID 副本；
     * 仅当为高德未返回的新增精选攻略且含坐标时，才补充为独立候选。
     */
    private List<PoiCandidate> dedupeAndEnrichWithGuides(List<PoiCandidate> raw, List<PoiGuideFavorite> tips) {
        Map<String, PoiCandidate> byId = new LinkedHashMap<>();
        Map<String, String> nameToId = new LinkedHashMap<>();
        for (PoiCandidate p : raw) {
            if (p == null || p.name() == null || p.name().isBlank()) continue;
            String idKey = p.poiId() != null && !p.poiId().isBlank() ? p.poiId() : (p.type() + ":" + p.name());
            String normName = normalizeName(p.name());
            if (byId.containsKey(idKey) || nameToId.containsKey(p.type() + ":" + normName)) {
                continue;
            }
            byId.put(idKey, p);
            nameToId.put(p.type() + ":" + normName, idKey);
        }

        for (PoiGuideFavorite g : tips) {
            if (g == null || g.getTitle() == null || g.getTitle().isBlank()) continue;
            String gNorm = normalizeName(g.getTitle());
            String matchedId = null;
            if (g.getPoiId() != null && byId.containsKey(g.getPoiId())) {
                matchedId = g.getPoiId();
            } else {
                for (Map.Entry<String, String> e : nameToId.entrySet()) {
                    if (!e.getKey().startsWith("attraction:")) continue;
                    String existingNorm = e.getKey().substring("attraction:".length());
                    if (existingNorm.equals(gNorm) || existingNorm.contains(gNorm) || gNorm.contains(existingNorm)) {
                        matchedId = e.getValue();
                        break;
                    }
                }
            }
            if (matchedId != null) {
                PoiCandidate old = byId.get(matchedId);
                String extra = g.getContent();
                if (extra != null && !extra.isBlank() && (old.tip() == null || !old.tip().contains(extra))) {
                    String mergedTip = (old.tip() == null || old.tip().isBlank()) ? extra : (old.tip() + "；" + extra);
                    boolean indoor = old.indoor() || (g.getIndoor() != null && g.getIndoor() == 1);
                    byId.put(matchedId, new PoiCandidate(
                            old.poiId(), old.name(), old.type(), old.address(),
                            old.lng(), old.lat(), old.cost(), old.durationMin(),
                            indoor, old.openHours(), mergedTip
                    ));
                }
            } else if (g.getLng() != null && g.getLat() != null) {
                String pid = g.getPoiId() != null && !g.getPoiId().isBlank() ? g.getPoiId() : "guide-" + g.getId();
                boolean indoor = g.getIndoor() != null && g.getIndoor() == 1;
                String tipText = g.getContent() != null && !g.getContent().isBlank()
                        ? g.getContent() : (g.getCity() + (indoor ? ";室内" : ""));
                PoiCandidate added = new PoiCandidate(
                        pid, g.getTitle(), "attraction", g.getCity(),
                        g.getLng(), g.getLat(), 0, 120, indoor, "09:00-17:30", tipText
                );
                byId.put(pid, added);
                nameToId.put("attraction:" + gNorm, pid);
            }
        }
        return new ArrayList<>(byId.values());
    }

    private String normalizeName(String name) {
        return name.replaceAll("[（(][^）)]*[）)]", "")
                .replaceAll("(风景名胜区|国家湿地公园|风景区|景区|公园|广场)$", "")
                .trim();
    }

    private String lodgingKeyword(String tier) {
        if (tier == null) {
            return "酒店";
        }
        if (tier.contains("经济")) {
            return "经济型酒店";
        }
        if (tier.contains("豪华")) {
            return "豪华酒店";
        }
        return "舒适酒店";
    }
}
