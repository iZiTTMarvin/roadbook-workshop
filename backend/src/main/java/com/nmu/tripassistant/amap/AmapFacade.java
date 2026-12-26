package com.nmu.tripassistant.amap;

import com.nmu.tripassistant.agent.dto.PoiCandidate;
import com.nmu.tripassistant.agent.dto.WeatherDay;
import com.nmu.tripassistant.common.util.Jsons;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

@Component
public class AmapFacade {

    private static final Logger log = LoggerFactory.getLogger(AmapFacade.class);

    private final AmapProperties properties;
    private final AmapMockClient mock = new AmapMockClient();
    private final AmapClient liveClient;
    private final StringRedisTemplate redis;

    @Autowired
    public AmapFacade(AmapProperties properties, AmapRateLimiter limiter, StringRedisTemplate redis) {
        this(properties, new AmapHttpClient(properties, limiter), redis);
    }

    AmapFacade(AmapProperties properties, AmapClient liveClient, StringRedisTemplate redis) {
        this.properties = properties;
        this.liveClient = liveClient;
        this.redis = redis;
    }

    public boolean mockMode() {
        return !properties.realEnabled();
    }

    public List<PoiCandidate> searchPoi(String city, String keyword, String type) {
        String mode = mockMode() ? "mock" : "live";
        String key = "amap:" + mode + ":poi:" + n(city) + ":" + n(keyword) + ":" + n(type);
        PoiCandidate[] cached = readCachedObject(key, PoiCandidate[].class);
        if (cached != null) {
            return Arrays.asList(cached);
        }
        if (mockMode()) {
            List<PoiCandidate> mockResult = mock.searchPoi(city, keyword, type);
            if (!mockResult.isEmpty()) {
                putCache(key, Jsons.toJson(mockResult), Duration.ofSeconds(Math.min(properties.getCacheTtlSeconds(), 1800)));
            }
            return mockResult;
        }
        try {
            List<PoiCandidate> liveResult = liveClient.searchPoi(city, keyword, type);
            if (liveResult != null && !liveResult.isEmpty()) {
                putCache(key, Jsons.toJson(liveResult), Duration.ofSeconds(properties.getCacheTtlSeconds()));
                return liveResult;
            }
            log.warn("amap live poi returned empty for city={}, keyword={}, falling back without caching", city, keyword);
        } catch (Exception e) {
            log.warn("amap live poi failed, fallback mock without long cache: {}", e.getMessage());
        }
        return mock.searchPoi(city, keyword, type);
    }

    public List<WeatherDay> weather(String city, int days) {
        String mode = mockMode() ? "mock" : "live";
        String key = "amap:" + mode + ":weather:" + n(city) + ":" + days;
        WeatherDay[] cached = readCachedObject(key, WeatherDay[].class);
        if (cached != null) {
            return Arrays.asList(cached);
        }
        if (mockMode()) {
            List<WeatherDay> mockResult = mock.weather(city, days);
            putCache(key, Jsons.toJson(mockResult), Duration.ofSeconds(1800));
            return mockResult;
        }
        try {
            List<WeatherDay> liveResult = liveClient.weather(city, days);
            if (liveResult != null && !liveResult.isEmpty()) {
                putCache(key, Jsons.toJson(liveResult), Duration.ofSeconds(Math.min(properties.getCacheTtlSeconds(), 3600)));
                return liveResult;
            }
        } catch (Exception e) {
            log.warn("amap live weather failed, fallback mock without long cache: {}", e.getMessage());
        }
        return mock.weather(city, days);
    }

    public AmapClient.RouteResult direction(double olng, double olat, double dlng, double dlat) {
        String mode = mockMode() ? "mock" : "live";
        String key = "amap:" + mode + ":dir:" + round(olng) + "," + round(olat) + ":" + round(dlng) + "," + round(dlat);
        AmapClient.RouteResult cached = readCachedObject(key, AmapClient.RouteResult.class);
        if (cached != null) {
            return cached;
        }
        if (mockMode()) {
            AmapClient.RouteResult mockResult = mock.direction(olng, olat, dlng, dlat);
            putCache(key, Jsons.toJson(mockResult), Duration.ofSeconds(1800));
            return mockResult;
        }
        try {
            AmapClient.RouteResult liveResult = liveClient.direction(olng, olat, dlng, dlat);
            if (liveResult != null) {
                putCache(key, Jsons.toJson(liveResult), Duration.ofSeconds(properties.getCacheTtlSeconds()));
                return liveResult;
            }
        } catch (Exception e) {
            log.warn("amap live direction failed, fallback mock without long cache: {}", e.getMessage());
        }
        return mock.direction(olng, olat, dlng, dlat);
    }

    private <T> T readCachedObject(String key, Class<T> type) {
        String raw = getCache(key);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Jsons.fromJson(raw, type);
        } catch (Exception e) {
            // 坏缓存自愈：删除损坏的缓存条目并回源，避免锁死 6 小时 500
            log.warn("corrupted redis cache key={} evicted: {}", key, e.getMessage());
            deleteCache(key);
            return null;
        }
    }

    private String getCache(String key) {
        if (redis == null) {
            return null;
        }
        try {
            return redis.opsForValue().get(key);
        } catch (Exception e) {
            log.debug("redis get skipped: {}", e.getMessage());
            return null;
        }
    }

    private void putCache(String key, String value, Duration ttl) {
        if (redis == null) {
            return;
        }
        try {
            redis.opsForValue().set(key, value, ttl);
        } catch (Exception e) {
            log.debug("redis set skipped: {}", e.getMessage());
        }
    }

    private void deleteCache(String key) {
        if (redis == null) {
            return;
        }
        try {
            redis.delete(key);
        } catch (Exception ignored) {
        }
    }

    private String n(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    private String round(double v) {
        return String.format(Locale.ROOT, "%.4f", v);
    }
}
