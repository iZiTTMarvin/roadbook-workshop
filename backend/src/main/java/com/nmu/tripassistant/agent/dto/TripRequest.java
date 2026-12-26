package com.nmu.tripassistant.agent.dto;

import java.math.BigDecimal;
import java.util.List;

public record TripRequest(
        String destination,
        String startDate,
        String endDate,
        Integer days,
        BigDecimal budgetLimit,
        String companions,
        String pace,
        String lodgingTier,
        String diet,
        String transport,
        List<String> mustSee,
        List<String> avoid,
        boolean slotsComplete,
        List<String> missingSlots,
        List<String> clarificationQuestions
) {
}
