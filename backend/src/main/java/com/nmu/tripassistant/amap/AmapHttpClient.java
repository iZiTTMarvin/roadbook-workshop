package com.nmu.tripassistant.amap;

import com.fasterxml.jackson.databind.JsonNode;
import com.nmu.tripassistant.agent.dto.PoiCandidate;
import com.nmu.tripassistant.agent.dto.WeatherDay;
import com.nmu.tripassistant.common.util.Jsons;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public class AmapHttpClient implements AmapClient {

    private static final Logger log = LoggerFactory.getLogger(AmapHttpClient.class);
    private static final Pattern INDOOR_NAME_OR_TYPE = Pattern.compile(
            "博物馆|美术馆|科技馆|纪念馆|展览馆|海洋馆|水族馆|图书馆|剧院|大剧院|艺术馆|规划馆|书店|商城|购物中心|室内|展馆|文化馆|体验馆|天文馆|自然馆"
    );
    private static final Map<String, String> CITY_ADCODE = Map.ofEntries(
            Map.entry("杭州", "330100"), Map.entry("成都", "510100"), Map.entry("西安", "610100"),
            Map.entry("厦门", "350200"), Map.entry("北京", "110000"), Map.entry("上海", "310000"),
            Map.entry("南京", "320100"), Map.entry("苏州", "320500"), Map.entry("重庆", "500000"),
            Map.entry("广州", "440100"), Map.entry("深圳", "440300"), Map.entry("青岛", "370200"),
            Map.entry("大理", "532901"), Map.entry("丽江", "530700"), Map.entry("桂林", "450300"),
            Map.entry("长沙", "430100"), Map.entry("武汉", "420100"), Map.entry("昆明", "530100"),
            Map.entry("三亚", "460200"), Map.entry("拉萨", "540100")
    );

    private final RestClient http;
    private final AmapProperties properties;
    private final AmapRateLimiter limiter;
    private final Map<String, String> dynamicAdcodes = new ConcurrentHashMap<>();

    public AmapHttpClient(AmapProperties properties, AmapRateLimiter limiter) {
        this.properties = properties;
        this.limiter = limiter;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) Duration.ofSeconds(3).toMillis());
        factory.setReadTimeout((int) Duration.ofSeconds(5).toMillis());
        this.http = RestClient.builder()
                .baseUrl("https://restapi.amap.com")
                .requestFactory(factory)
                .build();
    }

    @Override
    public List<PoiCandidate> searchPoi(String city, String keyword, String type) {
        limiter.acquire();
        String types = switch (type == null ? "" : type) {
            case "hotel" -> "100000";
            case "food" -> "050000";
            default -> "110000|140100|140200|140300|140400|140500|140600";
        };
        String body = http.get()
                .uri(uri -> uri.path("/v3/place/text")
                        .queryParam("key", properties.getWebKey())
                        .queryParam("keywords", keyword == null || keyword.isBlank() ? city : keyword)
                        .queryParam("city", city)
                        .queryParam("citylimit", "true")
                        .queryParam("types", types)
                        .queryParam("offset", 15)
                        .queryParam("page", 1)
                        .queryParam("extensions", "all")
                        .build())
                .retrieve()
                .body(String.class);
        JsonNode root = parseAndValidate(body, "place/text");
        List<PoiCandidate> list = new ArrayList<>();
        JsonNode pois = root.path("pois");
        if (pois.isArray()) {
            for (JsonNode n : pois) {
                String loc = n.path("location").asText("");
                String[] parts = loc.split(",");
                if (parts.length != 2) {
                    continue;
                }
                BigDecimal lng;
                BigDecimal lat;
                try {
                    lng = new BigDecimal(parts[0].trim());
                    lat = new BigDecimal(parts[1].trim());
                } catch (NumberFormatException e) {
                    continue;
                }
                String poiType = type == null || type.isBlank() ? "attraction" : type;
                String name = n.path("name").asText("");
                String rawType = n.path("type").asText("");
                String typecode = n.path("typecode").asText("");
                boolean indoor = detectIndoor(poiType, name, rawType, typecode);
                int cost = parseCost(n.path("biz_ext").path("cost").asText(""), poiType, keyword);
                String tip = buildTip(city, rawType, indoor);
                list.add(new PoiCandidate(
                        n.path("id").asText(),
                        name,
                        poiType,
                        n.path("address").asText(""),
                        lng,
                        lat,
                        cost,
                        estimateDuration(poiType),
                        indoor,
                        "09:00-17:30",
                        tip
                ));
            }
        }
        return list;
    }

    @Override
    public List<WeatherDay> weather(String city, int days) {
        String cityParam = resolveCityCode(city);
        limiter.acquire();
        String body = http.get()
                .uri(uri -> uri.path("/v3/weather/weatherInfo")
                        .queryParam("key", properties.getWebKey())
                        .queryParam("city", cityParam)
                        .queryParam("extensions", "all")
                        .build())
                .retrieve()
                .body(String.class);
        JsonNode root = parseAndValidate(body, "weatherInfo");
        List<WeatherDay> list = new ArrayList<>();
        JsonNode casts = root.path("forecasts").path(0).path("casts");
        int targetDays = Math.max(1, days);
        if (casts.isArray()) {
            for (JsonNode n : casts) {
                if (list.size() >= targetDays) {
                    break;
                }
                String weather = n.path("dayweather").asText("晴");
                boolean rainy = weather.contains("雨");
                list.add(new WeatherDay(
                        n.path("date").asText(LocalDate.now().plusDays(list.size()).toString()),
                        weather,
                        n.path("nighttemp").asText() + "~" + n.path("daytemp").asText() + "℃",
                        rainy,
                        rainy ? "雨具、薄外套" : "舒适层衣"
                ));
            }
        }
        if (list.isEmpty()) {
            throw new IllegalStateException("高德天气接口未返回预报数据: " + city);
        }
        while (list.size() < targetDays) {
            WeatherDay last = list.get(list.size() - 1);
            LocalDate nextDate;
            try {
                nextDate = LocalDate.parse(last.date()).plusDays(1);
            } catch (Exception e) {
                nextDate = LocalDate.now().plusDays(list.size());
            }
            String desc = last.weather().endsWith("（趋势预估）") ? last.weather() : last.weather() + "（趋势预估）";
            list.add(new WeatherDay(nextDate.toString(), desc, last.temperature(), last.rainy(), last.clothing()));
        }
        return list;
    }

    @Override
    public RouteResult direction(double originLng, double originLat, double destLng, double destLat) {
        limiter.acquire();
        String origin = originLng + "," + originLat;
        String dest = destLng + "," + destLat;
        String body = http.get()
                .uri(uri -> uri.path("/v3/direction/driving")
                        .queryParam("key", properties.getWebKey())
                        .queryParam("origin", origin)
                        .queryParam("destination", dest)
                        .queryParam("extensions", "base")
                        .build())
                .retrieve()
                .body(String.class);
        JsonNode root = parseAndValidate(body, "direction/driving");
        JsonNode path = root.path("route").path("paths").path(0);
        if (path.isMissingNode()) {
            throw new IllegalStateException("高德路径规划未返回有效路径");
        }
        String polyline = extractPolyline(path);
        return new RouteResult(
                path.path("duration").asInt(600),
                path.path("distance").asInt(1000),
                polyline,
                "driving"
        );
    }

    static String extractPolyline(JsonNode path) {
        StringBuilder sb = new StringBuilder();
        JsonNode steps = path.path("steps");
        if (steps.isArray()) {
            for (JsonNode step : steps) {
                String seg = step.path("polyline").asText("");
                if (!seg.isBlank()) {
                    if (!sb.isEmpty()) {
                        sb.append(';');
                    }
                    sb.append(seg);
                }
            }
        }
        if (sb.isEmpty()) {
            String direct = path.path("polyline").asText("");
            if (!direct.isBlank()) {
                sb.append(direct);
            }
        }
        return downsamplePolyline(sb.toString(), 240);
    }

    static String downsamplePolyline(String polyline, int maxPoints) {
        if (polyline == null || polyline.isBlank()) {
            return "";
        }
        String[] pts = polyline.split(";");
        if (pts.length <= maxPoints) {
            return polyline;
        }
        StringBuilder out = new StringBuilder();
        double step = (double) (pts.length - 1) / (maxPoints - 1);
        for (int i = 0; i < maxPoints; i++) {
            int idx = (i == maxPoints - 1) ? pts.length - 1 : (int) Math.round(i * step);
            if (i > 0) {
                out.append(';');
            }
            out.append(pts[idx]);
        }
        return out.toString();
    }

    static boolean detectIndoor(String poiType, String name, String rawType, String typecode) {
        if ("hotel".equals(poiType) || "food".equals(poiType)) {
            return true;
        }
        if (typecode != null && (typecode.startsWith("1401") || typecode.startsWith("1402")
                || typecode.startsWith("1403") || typecode.startsWith("1404")
                || typecode.startsWith("1405") || typecode.startsWith("1406"))) {
            return true;
        }
        String merged = (name == null ? "" : name) + " " + (rawType == null ? "" : rawType);
        return INDOOR_NAME_OR_TYPE.matcher(merged).find();
    }

    private String resolveCityCode(String city) {
        if (city == null || city.isBlank()) {
            return "";
        }
        String clean = city.trim();
        if (clean.endsWith("市") && clean.length() > 2) {
            clean = clean.substring(0, clean.length() - 1);
        }
        String mapped = CITY_ADCODE.get(clean);
        if (mapped != null) {
            return mapped;
        }
        String cached = dynamicAdcodes.get(clean);
        if (cached != null) {
            return cached;
        }
        try {
            limiter.acquire();
            String query = clean;
            String body = http.get()
                    .uri(uri -> uri.path("/v3/config/district")
                            .queryParam("key", properties.getWebKey())
                            .queryParam("keywords", query)
                            .queryParam("subdistrict", 0)
                            .build())
                    .retrieve()
                    .body(String.class);
            JsonNode root = parseAndValidate(body, "config/district");
            String adcode = root.path("districts").path(0).path("adcode").asText("");
            if (!adcode.isBlank()) {
                dynamicAdcodes.put(clean, adcode);
                return adcode;
            }
        } catch (Exception e) {
            log.debug("resolve adcode via district api failed for {}: {}", clean, e.getMessage());
        }
        return city;
    }

    static JsonNode parseAndValidate(String body, String apiName) {
        JsonNode root;
        try {
            root = Jsons.mapper().readTree(body == null ? "{}" : body);
        } catch (Exception e) {
            log.warn("amap {} json parse failed: {}", apiName, e.getMessage());
            throw new IllegalStateException("高德响应解析失败: " + apiName, e);
        }
        String status = root.path("status").asText("");
        if (!"1".equals(status)) {
            String info = root.path("info").asText("unknown");
            String code = root.path("infocode").asText("");
            throw new IllegalStateException("高德接口异常[" + apiName + "]: " + info + "(" + code + ")");
        }
        return root;
    }

    private String buildTip(String city, String rawType, boolean indoor) {
        StringBuilder sb = new StringBuilder();
        if (city != null && !city.isBlank()) {
            sb.append(city);
        }
        if (indoor) {
            if (!sb.isEmpty()) sb.append(';');
            sb.append("室内");
        }
        if (rawType != null && !rawType.isBlank()) {
            String first = rawType.split(";")[0];
            if (!first.isBlank()) {
                if (!sb.isEmpty()) sb.append(';');
                sb.append(first);
            }
        }
        return sb.toString();
    }

    private int parseCost(String rawCost, String type, String keyword) {
        if (rawCost != null && !rawCost.isBlank()) {
            try {
                int v = (int) Math.round(Double.parseDouble(rawCost.trim()));
                if (v >= 0) {
                    return v;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return switch (type.toLowerCase(Locale.ROOT)) {
            case "hotel" -> {
                if (keyword != null && keyword.contains("经济")) yield 320;
                if (keyword != null && keyword.contains("豪华")) yield 980;
                yield 560;
            }
            case "food" -> 85;
            default -> 40;
        };
    }

    private int estimateDuration(String type) {
        return switch (type.toLowerCase(Locale.ROOT)) {
            case "hotel" -> 0;
            case "food" -> 60;
            default -> 120;
        };
    }
}
