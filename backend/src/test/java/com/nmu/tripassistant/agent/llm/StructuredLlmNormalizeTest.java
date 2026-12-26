package com.nmu.tripassistant.agent.llm;

import com.nmu.tripassistant.common.util.Jsons;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class StructuredLlmNormalizeTest {

    public record DayPick(int dayIndex, String theme, List<String> poiIds) {
    }

    public record PlanSpec(List<DayPick> days) {
    }

    @Test
    void duplicateKeysInSameObjectAreCollapsedForRecordBinding() {
        String raw = "```json\n{\"days\":[{\"dayIndex\":1,\"theme\":\"初稿主题\",\"dayIndex\":1,\"theme\":\"定稿室内游\",\"poiIds\":[\"P1\"]}]}\n```";
        String normalized = StructuredLlm.normalizeJson(StructuredLlm.stripFence(raw));
        PlanSpec plan = Jsons.fromJson(normalized, PlanSpec.class);
        assertNotNull(plan);
        assertEquals(1, plan.days().size());
        assertEquals("定稿室内游", plan.days().get(0).theme());
        assertEquals(List.of("P1"), plan.days().get(0).poiIds());
    }

    @Test
    void malformedJsonPassesThroughWithoutThrowing() {
        assertEquals("{broken", StructuredLlm.normalizeJson("{broken"));
        assertEquals(null, StructuredLlm.normalizeJson(null));
    }
}
