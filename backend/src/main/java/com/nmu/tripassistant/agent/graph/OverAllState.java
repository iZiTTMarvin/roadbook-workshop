package com.nmu.tripassistant.agent.graph;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 图全局状态。对齐 Spring AI Alibaba Graph 的 OverAllState：按 key 读写、支持 Replace/Append 合并。
 */
public class OverAllState {

    private final Map<String, Object> data = new LinkedHashMap<>();

    public OverAllState() {
    }

    public OverAllState(Map<String, Object> initial) {
        if (initial != null) {
            data.putAll(initial);
        }
    }

    public Map<String, Object> data() {
        return data;
    }

    public OverAllState put(String key, Object value) {
        data.put(key, value);
        return this;
    }

    @SuppressWarnings("unchecked")
    public <T> Optional<T> value(String key) {
        return Optional.ofNullable((T) data.get(key));
    }

    public <T> Optional<T> value(String key, Class<T> type) {
        Object raw = data.get(key);
        if (raw == null) {
            return Optional.empty();
        }
        return Optional.of(type.cast(raw));
    }

    public String str(String key) {
        Object v = data.get(key);
        return v == null ? null : String.valueOf(v);
    }

    public int intValue(String key, int defaultValue) {
        Object v = data.get(key);
        if (v instanceof Number n) {
            return n.intValue();
        }
        return defaultValue;
    }
}
