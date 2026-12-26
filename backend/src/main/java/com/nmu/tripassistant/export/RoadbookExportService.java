package com.nmu.tripassistant.export;

import com.nmu.tripassistant.agent.dto.BudgetBreakdown;
import com.nmu.tripassistant.agent.dto.Critique;
import com.nmu.tripassistant.agent.dto.ItineraryItem;
import com.nmu.tripassistant.agent.dto.PackingList;
import com.nmu.tripassistant.common.util.Jsons;
import com.nmu.tripassistant.trip.entity.TripPlanVersion;
import com.nmu.tripassistant.trip.entity.TripTaskSession;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class RoadbookExportService {

    public String toMarkdown(TripTaskSession session, TripPlanVersion version) {
        ItineraryItem.Draft draft = Jsons.fromJson(version.getItineraryJson(), ItineraryItem.Draft.class);
        BudgetBreakdown budget = Jsons.fromJson(version.getBudgetJson(), BudgetBreakdown.class);
        PackingList packing = Jsons.fromJson(version.getPackingJson(), PackingList.class);
        Critique critique = Jsons.fromJson(version.getCritiqueJson(), Critique.class);

        String dest = draft != null && draft.destination() != null ? draft.destination() : safe(session.getDestination());
        List<ItineraryItem.DayPlan> days = draft != null && draft.days() != null ? draft.days() : List.of();

        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(dest).append(" ").append(days.size()).append("日路书\n\n");
        sb.append("- 任务号：`").append(safe(session.getTaskId())).append("`\n");
        sb.append("- 版本：v").append(version.getVersionNo()).append("（").append(safe(session.getPlanMode())).append("）\n");
        if (budget != null && budget.total() != null) {
            sb.append("- 预算合计：¥").append(budget.total());
            if (budget.limit() != null) {
                sb.append(" / 上限 ¥").append(budget.limit());
            }
            sb.append("\n");
        }
        if (critique != null) {
            sb.append("- 质检状态：").append(critique.passed() ? "通过" : "带提示落库")
                    .append("（POI 回验 ").append(critique.poiVerified()).append("/").append(critique.poiTotal()).append("）\n");
        }
        if (draft != null && draft.narrative() != null && !draft.narrative().isBlank()) {
            sb.append("\n> ").append(draft.narrative()).append("\n");
        }
        sb.append("\n");

        for (ItineraryItem.DayPlan day : days) {
            sb.append("## 第 ").append(day.dayIndex()).append(" 日 · ").append(safe(day.date()))
                    .append(" · ").append(safe(day.theme())).append("\n\n");
            sb.append("天气：").append(safe(day.weather())).append("\n\n");
            List<ItineraryItem> items = day.items() == null ? List.of() : day.items();
            for (ItineraryItem item : items) {
                sb.append("- **").append(safe(item.timeSlot())).append("** ").append(safe(item.name()));
                if (item.cost() != null) {
                    sb.append(" · ¥").append(item.cost());
                }
                if (item.poiId() != null && !item.poiId().isBlank()) {
                    sb.append(" · `").append(item.poiId()).append("`");
                }
                if (item.notes() != null && !item.notes().isBlank()) {
                    sb.append("（").append(item.notes()).append("）");
                }
                sb.append("\n");
            }
            sb.append("\n");
        }

        if (budget != null) {
            sb.append("## 分档预算\n\n");
            sb.append("| 类目 | 金额 |\n| --- | --- |\n");
            sb.append("| 门票 | ¥").append(nz(budget.ticket())).append(" |\n");
            sb.append("| 交通 | ¥").append(nz(budget.transport())).append(" |\n");
            sb.append("| 住宿 | ¥").append(nz(budget.lodging())).append(" |\n");
            sb.append("| 餐饮 | ¥").append(nz(budget.food())).append(" |\n");
            sb.append("| **合计** | **¥").append(nz(budget.total())).append("** |\n\n");
        }

        if (draft != null && draft.cityTips() != null && !draft.cityTips().isEmpty()) {
            sb.append("## 城市精选攻略\n\n");
            for (String tip : draft.cityTips()) {
                sb.append("- ").append(tip).append("\n");
            }
            sb.append("\n");
        }

        if (packing != null) {
            sb.append("## 行前清单\n\n");
            appendListMd(sb, "衣物装备", packing.clothes());
            appendListMd(sb, "证件预约", packing.documents());
            appendListMd(sb, "其他备品", packing.extras());
            sb.append("\n");
        }

        if (critique != null && critique.issues() != null && !critique.issues().isEmpty()) {
            sb.append("## 自反思审查提示\n\n");
            for (String issue : critique.issues()) {
                sb.append("- ").append(issue).append("\n");
            }
        }
        return sb.toString();
    }

    /**
     * 基于结构化路书对象直接构建语义完整、全字符转义的打印级 HTML。
     */
    public String toHtml(TripTaskSession session, TripPlanVersion version) {
        ItineraryItem.Draft draft = Jsons.fromJson(version.getItineraryJson(), ItineraryItem.Draft.class);
        BudgetBreakdown budget = Jsons.fromJson(version.getBudgetJson(), BudgetBreakdown.class);
        PackingList packing = Jsons.fromJson(version.getPackingJson(), PackingList.class);
        Critique critique = Jsons.fromJson(version.getCritiqueJson(), Critique.class);

        String dest = draft != null && draft.destination() != null ? draft.destination() : safe(session.getDestination());
        List<ItineraryItem.DayPlan> days = draft != null && draft.days() != null ? draft.days() : List.of();

        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"UTF-8\">");
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">");
        sb.append("<title>").append(esc(dest)).append(" ").append(days.size()).append("日路书</title>");
        sb.append("<style>");
        sb.append("body{font-family:\"Noto Serif SC\",\"Songti SC\",\"PingFang SC\",serif;background:#f4efe6;color:#1c1915;padding:40px 24px;max-width:780px;margin:auto;line-height:1.75}");
        sb.append("header{border-bottom:2px solid #c9bda8;padding-bottom:16px;margin-bottom:24px}");
        sb.append("h1{font-size:28px;margin:0 0 8px}h2{font-size:19px;margin:24px 0 10px;border-left:4px solid #0f6e62;padding-left:10px}");
        sb.append(".meta{font-size:13px;color:#4a433a}.card{background:#fffaf1;border:1px solid #c9bda8;padding:16px 20px;margin-bottom:16px;page-break-inside:avoid}");
        sb.append("ul{margin:8px 0;padding-left:20px}li{margin:6px 0}code{background:#efe6d4;padding:1px 5px;font-size:12px}");
        sb.append("table{width:100%;border-collapse:collapse;margin-top:8px}th,td{border:1px solid #c9bda8;padding:8px 12px;text-align:left;font-size:14px}");
        sb.append(".warn{color:#9a3412;font-weight:600}.ok{color:#0f6e62;font-weight:600}");
        sb.append("@media print{body{background:#fff;padding:0}.card{box-shadow:none}}");
        sb.append("</style></head><body>");

        sb.append("<header><h1>").append(esc(dest)).append(" ").append(days.size()).append("日旅行路书</h1>");
        sb.append("<div class=\"meta\">任务号：<code>").append(esc(safe(session.getTaskId()))).append("</code> · 版本：v")
                .append(version.getVersionNo()).append(" · 模式：").append(esc(safe(session.getPlanMode()))).append("</div>");
        if (draft != null && draft.narrative() != null && !draft.narrative().isBlank()) {
            sb.append("<p class=\"meta\">").append(esc(draft.narrative())).append("</p>");
        }
        sb.append("</header>");

        for (ItineraryItem.DayPlan day : days) {
            sb.append("<section class=\"card\"><h2>第 ").append(day.dayIndex()).append(" 日 · ")
                    .append(esc(safe(day.date()))).append(" · ").append(esc(safe(day.theme()))).append("</h2>");
            sb.append("<div class=\"meta\">天气：").append(esc(safe(day.weather()))).append("</div><ul>");
            List<ItineraryItem> items = day.items() == null ? List.of() : day.items();
            for (ItineraryItem item : items) {
                sb.append("<li><strong>").append(esc(safe(item.timeSlot()))).append("</strong> ")
                        .append(esc(safe(item.name())));
                if (item.cost() != null) {
                    sb.append(" · ¥").append(esc(item.cost().toPlainString()));
                }
                if (item.poiId() != null && !item.poiId().isBlank()) {
                    sb.append(" <code>").append(esc(item.poiId())).append("</code>");
                }
                if (item.notes() != null && !item.notes().isBlank()) {
                    sb.append("<div class=\"meta\">").append(esc(item.notes())).append("</div>");
                }
                sb.append("</li>");
            }
            sb.append("</ul></section>");
        }

        if (budget != null) {
            sb.append("<section class=\"card\"><h2>分档预算</h2><table>");
            sb.append("<tr><th>门票</th><td>¥").append(esc(nz(budget.ticket()))).append("</td></tr>");
            sb.append("<tr><th>交通</th><td>¥").append(esc(nz(budget.transport()))).append("</td></tr>");
            sb.append("<tr><th>住宿</th><td>¥").append(esc(nz(budget.lodging()))).append("</td></tr>");
            sb.append("<tr><th>餐饮</th><td>¥").append(esc(nz(budget.food()))).append("</td></tr>");
            sb.append("<tr><th>合计</th><td><strong>¥").append(esc(nz(budget.total()))).append("</strong>");
            if (budget.limit() != null) {
                sb.append(" / 预算上限 ¥").append(esc(budget.limit().toPlainString()));
            }
            sb.append("</td></tr></table>");
            if (budget.comment() != null && !budget.comment().isBlank()) {
                sb.append("<p class=\"").append(budget.overBudget() ? "warn" : "ok").append("\">")
                        .append(esc(budget.comment())).append("</p>");
            }
            sb.append("</section>");
        }

        if (critique != null) {
            sb.append("<section class=\"card\"><h2>自反思与事实核验报告</h2>");
            sb.append("<p class=\"").append(critique.passed() ? "ok" : "warn").append("\">状态：")
                    .append(critique.passed() ? "全部约束通过" : "存在提示项")
                    .append(" · POI 高德回验：").append(critique.poiVerified()).append("/").append(critique.poiTotal()).append("</p>");
            if (critique.issues() != null && !critique.issues().isEmpty()) {
                sb.append("<ul>");
                for (String issue : critique.issues()) {
                    sb.append("<li>").append(esc(issue)).append("</li>");
                }
                sb.append("</ul>");
            }
            sb.append("</section>");
        }

        if (draft != null && draft.cityTips() != null && !draft.cityTips().isEmpty()) {
            sb.append("<section class=\"card\"><h2>城市精选攻略</h2><ul>");
            for (String tip : draft.cityTips()) {
                sb.append("<li>").append(esc(tip)).append("</li>");
            }
            sb.append("</ul></section>");
        }

        if (packing != null) {
            sb.append("<section class=\"card\"><h2>行前清单</h2><ul>");
            appendListHtml(sb, "衣物装备", packing.clothes());
            appendListHtml(sb, "证件预约", packing.documents());
            appendListHtml(sb, "其他备品", packing.extras());
            sb.append("</ul></section>");
        }

        sb.append("</body></html>");
        return sb.toString();
    }

    private void appendListMd(StringBuilder sb, String label, List<String> list) {
        if (list == null || list.isEmpty()) return;
        sb.append("- **").append(label).append("**：").append(String.join("、", list)).append("\n");
    }

    private void appendListHtml(StringBuilder sb, String label, List<String> list) {
        if (list == null || list.isEmpty()) return;
        sb.append("<li><strong>").append(esc(label)).append("：</strong>")
                .append(esc(String.join("、", list))).append("</li>");
    }

    private String safe(String s) {
        return s == null ? "" : s;
    }

    private String nz(Object v) {
        return v == null ? "0" : String.valueOf(v);
    }

    public static String esc(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length() + 16);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }
}
