package com.nmu.tripassistant.agent.dto;

import java.math.BigDecimal;
import java.util.List;

public record PatchIntent(
        List<Integer> affectedDays,
        String instruction,
        String constraintType,
        Boolean preferIndoor,
        BigDecimal newBudgetLimit,
        String newPace,
        String newLodgingTier,
        List<String> addMustSee,
        List<String> avoidNames
) {
    public PatchIntent(List<Integer> affectedDays, String instruction, String constraintType) {
        this(affectedDays, instruction, constraintType, false, null, null, null, List.of(), List.of());
    }
}
