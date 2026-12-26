package com.nmu.tripassistant.amap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 基于 Redis Lua 原子计数的高德 QPS 节流器。
 * 使用单条 Lua 脚本原子执行 INCR + EXPIRE，防止断连产生永久无 TTL 键；
 * 超过每秒配额时短暂平滑等待至下一窗口。
 */
@Component
public class AmapRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(AmapRateLimiter.class);
    private static final int MAX_WAIT_SLOTS = 4;
    private static final DefaultRedisScript<Long> INCR_WITH_TTL = new DefaultRedisScript<>(
            "local c = redis.call('INCR', KEYS[1]); if c == 1 then redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1])) end; return c",
            Long.class
    );

    private final StringRedisTemplate redis;
    private final AmapProperties properties;
    private final AtomicLong localSec = new AtomicLong(-1);
    private final AtomicInteger localCount = new AtomicInteger(0);

    public AmapRateLimiter(StringRedisTemplate redis, AmapProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    public void acquire() {
        int limit = Math.max(1, properties.getQps());
        for (int attempt = 0; attempt < MAX_WAIT_SLOTS; attempt++) {
            long nowMs = System.currentTimeMillis();
            long sec = nowMs / 1000;
            long count = increment(sec);
            if (count <= limit) {
                return;
            }
            long waitMs = Math.max(80L, (sec + 1) * 1000L - System.currentTimeMillis() + 20L);
            try {
                Thread.sleep(Math.min(waitMs, 1100L));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("高德限流等待被中断", e);
            }
        }
        throw new IllegalStateException("高德接口达到 QPS 上限，请稍后重试");
    }

    private long increment(long sec) {
        if (redis != null) {
            try {
                Long count = redis.execute(INCR_WITH_TTL, List.of("amap:qps:" + sec), "2");
                if (count != null) {
                    return count;
                }
            } catch (Exception e) {
                log.debug("redis rate limiter fallback local: {}", e.getMessage());
            }
        }
        synchronized (this) {
            if (localSec.get() != sec) {
                localSec.set(sec);
                localCount.set(0);
            }
            return localCount.incrementAndGet();
        }
    }
}
