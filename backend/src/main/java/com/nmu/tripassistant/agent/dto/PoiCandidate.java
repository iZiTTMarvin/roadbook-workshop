package com.nmu.tripassistant.agent.dto;

import java.math.BigDecimal;

public record PoiCandidate(
        String poiId,
        String name,
        String type,
        String address,
        BigDecimal lng,
        BigDecimal lat,
        Integer cost,
        Integer durationMin,
        boolean indoor,
        String openHours,
        String tip
) {
}
