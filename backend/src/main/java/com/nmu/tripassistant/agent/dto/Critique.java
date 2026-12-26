package com.nmu.tripassistant.agent.dto;

import java.util.List;

public record Critique(
        boolean passed,
        List<String> issues,
        List<String> revisionNotes,
        int poiVerified,
        int poiTotal,
        boolean needReduceBudget,
        List<Integer> needIndoorDays,
        List<String> avoidPoiNames
) {
    public Critique(boolean passed, List<String> issues, List<String> revisionNotes, int poiVerified, int poiTotal) {
        this(passed, issues, revisionNotes, poiVerified, poiTotal, false, List.of(), List.of());
    }
}
