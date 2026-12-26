package com.nmu.tripassistant.export;

import com.nmu.tripassistant.agent.dto.BudgetBreakdown;
import com.nmu.tripassistant.agent.dto.Critique;
import com.nmu.tripassistant.agent.dto.ItineraryItem;
import com.nmu.tripassistant.agent.dto.PackingList;
import com.nmu.tripassistant.common.util.Jsons;
import com.nmu.tripassistant.trip.entity.TripPlanVersion;
import com.nmu.tripassistant.trip.entity.TripTaskSession;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoadbookExportServiceTest {

    private final RoadbookExportService service = new RoadbookExportService();

    @Test
    void htmlExportEscapesSpecialCharsAndProducesWellFormedTags() {
        TripTaskSession session = new TripTaskSession();
        session.setTaskId("task-1");
        session.setDestination("杭州<script>");
        session.setPlanMode("MULTI");

        ItineraryItem item = new ItineraryItem(
                "西湖 & \"断桥\" '景点'", "attraction", "hz-1",
                new BigDecimal("120.14"), new BigDecimal("30.24"), "上午", 120,
                BigDecimal.ZERO, "含<img src=x onerror=1>", null, false
        );
        ItineraryItem.Draft draft = new ItineraryItem.Draft(
                "杭州<script>",
                List.of(new ItineraryItem.DayPlan(1, "2026-05-01", "慢游", "晴", List.of(item))),
                "叙事",
                List.of("清晨避开团客")
        );
        TripPlanVersion ver = new TripPlanVersion();
        ver.setVersionNo(1);
        ver.setItineraryJson(Jsons.toJson(draft));
        ver.setBudgetJson(Jsons.toJson(new BudgetBreakdown(
                BigDecimal.ZERO, BigDecimal.valueOf(60), BigDecimal.ZERO, BigDecimal.valueOf(80),
                BigDecimal.valueOf(140), BigDecimal.valueOf(500), false, "预算可控")));
        ver.setPackingJson(Jsons.toJson(new PackingList(List.of("步行鞋"), List.of("身份证"), List.of())));
        ver.setCritiqueJson(Jsons.toJson(new Critique(true, List.of(), List.of(), 1, 1)));

        String html = service.toHtml(session, ver);
        assertFalse(html.contains("<script>"));
        assertFalse(html.contains("<img "));
        assertTrue(html.contains("&lt;script&gt;"));
        assertTrue(html.contains("&quot;断桥&quot;"));
        assertTrue(html.contains("<h1>"));
        assertTrue(html.contains("</h1>"));
        assertTrue(html.contains("<h2>"));
        assertTrue(html.contains("</h2>"));
        assertTrue(html.contains("<table>"));
        assertTrue(html.contains("</table>"));
        assertTrue(html.contains("城市精选攻略"));
        assertFalse(html.contains("\n# "));
    }

    @Test
    void markdownExportHandlesNullSubFieldsSafely() {
        TripTaskSession session = new TripTaskSession();
        session.setTaskId("task-null");
        session.setDestination("成都");
        session.setPlanMode("SINGLE");

        TripPlanVersion ver = new TripPlanVersion();
        ver.setVersionNo(1);
        ver.setItineraryJson(Jsons.toJson(new ItineraryItem.Draft("成都", List.of(), null, null)));

        String md = service.toMarkdown(session, ver);
        assertTrue(md.contains("# 成都 0日路书"));
    }
}
