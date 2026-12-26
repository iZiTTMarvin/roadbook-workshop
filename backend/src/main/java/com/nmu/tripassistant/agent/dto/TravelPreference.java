package com.nmu.tripassistant.agent.dto;

import java.util.List;

public record TravelPreference(
        String companions,
        String pace,
        String lodgingTier,
        String diet,
        List<String> interests
) {
    public static TravelPreference defaults() {
        return new TravelPreference("情侣", "适中", "舒适型", "无忌口", List.of("风景", "美食"));
    }
}
