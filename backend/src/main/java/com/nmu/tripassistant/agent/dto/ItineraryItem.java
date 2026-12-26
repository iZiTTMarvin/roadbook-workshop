package com.nmu.tripassistant.agent.dto;

import java.math.BigDecimal;
import java.util.List;

public record ItineraryItem(
        String name,
        String type,
        String poiId,
        BigDecimal lng,
        BigDecimal lat,
        String timeSlot,
        Integer durationMin,
        BigDecimal cost,
        String notes,
        String polyline,
        Boolean indoor
) {
    public ItineraryItem(String name, String type, String poiId, BigDecimal lng, BigDecimal lat,
                         String timeSlot, Integer durationMin, BigDecimal cost, String notes, String polyline) {
        this(name, type, poiId, lng, lat, timeSlot, durationMin, cost, notes, polyline, null);
    }

    public record DayPlan(
            int dayIndex,
            String date,
            String theme,
            String weather,
            List<ItineraryItem> items
    ) {
    }

    public record Draft(
            String destination,
            List<DayPlan> days,
            String narrative,
            List<String> cityTips
    ) {
        public Draft(String destination, List<DayPlan> days, String narrative) {
            this(destination, days, narrative, List.of());
        }
    }
}
