package com.nmu.tripassistant.agent.node;

import com.nmu.tripassistant.agent.dto.TravelPreference;
import com.nmu.tripassistant.agent.dto.TripRequest;
import com.nmu.tripassistant.agent.graph.OverAllState;
import com.nmu.tripassistant.agent.graph.TripStateKeys;
import com.nmu.tripassistant.agent.llm.StructuredLlm;
import com.nmu.tripassistant.agent.trace.AgentTraceService;
import com.nmu.tripassistant.trip.dto.CreateTripForm;
import com.nmu.tripassistant.ws.TripProgressHub;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class IntentRouterNode {

    private static final Pattern ORIGIN_PHRASE = Pattern.compile(
            "从[\\u4e00-\\u9fa5]{2,4}?(?:市)?(?:出发|(?:坐|乘)?[A-Za-z0-9]{0,6}(?:高铁|动车|飞机|火车)|开车|自驾|飞(?=[\\u4e00-\\u9fa5]{2})|(?=[去到]))"
    );
    private static final Pattern CITY = Pattern.compile(
            "(?:去|到|游|玩)([\\u4e00-\\u9fa5]{2,4}?)(?=[玩旅游待住吃看逛的一二三四五六七八九十两\\d天日预低慢带跟和想买，。,.!！?？\\s]|$)"
    );
    private static final Pattern DAYS = Pattern.compile("([一二三四五六七八九十两\\d]+)\\s*[天日]");
    // 预算数字必须紧跟明确前缀或后缀（禁止裸数字抢跑年份 2026 / 车次 G1234）
    private static final Pattern BUDGET_PREFIX = Pattern.compile("(?:预算|花费|控制在|不超过|上限|大概|大约)\\s*(\\d{3,6})");
    private static final Pattern BUDGET_SUFFIX = Pattern.compile("(?<![\\dGDCKTZgdcktz])(\\d{3,6})\\s*(?:元|块|rmb|RMB|以内)");
    private static final Pattern BUDGET_K = Pattern.compile("([一二两三四五六七八九十\\d])\\s*千");
    private static final Pattern AVOID = Pattern.compile("(?:不去|避开|别去|不要去)([\\u4e00-\\u9fa5]{2,8}?)(?=[和与、,，。!！?？\\s预低慢玩去]|$)");

    public static final List<String> CITIES = List.of(
            "杭州", "成都", "西安", "北京", "上海", "厦门", "南京", "苏州", "重庆",
            "广州", "深圳", "青岛", "大理", "丽江", "桂林", "长沙", "武汉", "昆明", "三亚", "拉萨"
    );

    // 按长度降序排，且避免同义子串（如 大熊猫 vs 熊猫）重复添加
    private static final List<String> KNOWN_MUST_SEE = List.of(
            "陕西历史博物馆", "浙江省博物馆", "成都博物馆", "国家博物馆", "上海博物馆", "丝绸博物馆",
            "大唐不夜城", "南锣鼓巷", "布达拉宫", "大熊猫", "灵隐寺", "雷峰塔", "河坊街",
            "杜甫草堂", "宽窄巷子", "金沙遗址", "兵马俑", "回民街", "钟鼓楼", "鼓浪屿", "环岛路",
            "南普陀", "植物园", "天安门", "颐和园", "武康路", "夫子庙", "中山陵", "拙政园",
            "洪崖洞", "黄鹤楼", "亚龙湾", "橘子洲", "西湖", "西溪", "熊猫", "锦里", "城墙",
            "陕历博", "故宫", "天坛", "外滩", "豫园"
    );

    private final StructuredLlm llm;
    private final TripProgressHub hub;
    private final AgentTraceService traces;

    public IntentRouterNode(StructuredLlm llm, TripProgressHub hub, AgentTraceService traces) {
        this.llm = llm;
        this.hub = hub;
        this.traces = traces;
    }

    public Map<String, Object> apply(OverAllState state) {
        String taskId = state.str(TripStateKeys.TASK_ID);
        hub.started(taskId, "IntentRouter", "解析需求并补全槽位");
        long t0 = System.currentTimeMillis();
        CreateTripForm form = state.value(TripStateKeys.FORM, CreateTripForm.class).orElse(null);
        TravelPreference pref = state.value(TripStateKeys.PREFERENCE, TravelPreference.class)
                .orElse(TravelPreference.defaults());
        String raw = state.str(TripStateKeys.RAW_INPUT);

        TripRequest parsed = heuristic(form, pref, raw);
        Integer tokenUsage = null;
        if (llm.enabled()) {
            StructuredLlm.LlmResult<TripRequest> llmRes = llm.generateWithUsage(TripRequest.class,
                    "你是旅行需求解析智能体。把用户自然语言和表单合并为结构化行程请求。"
                            + "destination（仅保留标准中文城市名，不带'市'）、days（1-14整数）必填。"
                            + "缺槽位时 slotsComplete=false 并给出简洁 clarificationQuestions。"
                            + "日期用 yyyy-MM-dd，预算用正数纯数字。",
                    "表单=" + form + "\n用户长期偏好=" + pref + "\n用户原话=" + raw + "\n启发式初解=" + parsed);
            tokenUsage = llmRes.totalTokens();
            if (llmRes.value() != null) {
                parsed = merge(form, parsed, llmRes.value());
            }
        }

        String dest = normalizeCity(parsed.destination());
        Integer days = sanitizeDays(parsed.days());
        String startDate = parsed.startDate();
        String endDate = parsed.endDate();
        if (days != null) {
            LocalDate start = parseDateOrDefault(startDate);
            startDate = start.toString();
            endDate = start.plusDays(days - 1L).toString();
        }

        List<String> missing = new ArrayList<>();
        List<String> questions = new ArrayList<>();
        if (blank(dest)) {
            missing.add("destination");
            questions.add("请问您想去哪座城市旅行？（如杭州、成都、西安、厦门、北京、上海等）");
        }
        if (days == null) {
            missing.add("days");
            questions.add("计划游玩几天？（支持 1~14 天）");
        }
        boolean complete = missing.isEmpty();
        TripRequest result = new TripRequest(
                dest,
                startDate,
                endDate,
                days == null ? 1 : days,
                positiveOrNull(parsed.budgetLimit()),
                parsed.companions(),
                parsed.pace(),
                parsed.lodgingTier(),
                parsed.diet(),
                parsed.transport(),
                parsed.mustSee() == null ? List.of() : parsed.mustSee(),
                parsed.avoid() == null ? List.of() : parsed.avoid(),
                complete,
                missing,
                complete ? List.of() : questions
        );
        traces.agent(taskId, "IntentRouter", raw, (int) (System.currentTimeMillis() - t0),
                tokenUsage, complete ? "ok" : "clarify",
                complete ? (result.destination() + "/" + result.days() + "d") : String.join(",", missing));
        hub.finished(taskId, "IntentRouter", complete ? "槽位齐全，进入检索" : "缺少必填槽位，等待补充",
                Map.of(
                        "destination", result.destination() == null ? "" : result.destination(),
                        "days", complete ? result.days() : "",
                        "budgetLimit", result.budgetLimit() == null ? "" : result.budgetLimit(),
                        "pace", result.pace() == null ? "" : result.pace(),
                        "lodgingTier", result.lodgingTier() == null ? "" : result.lodgingTier(),
                        "slotsComplete", complete
                ));
        String route = complete ? "collect" : "clarify";
        return Map.of(
                TripStateKeys.TRIP_REQUEST, result,
                TripStateKeys.ROUTE, route
        );
    }

    private TripRequest heuristic(CreateTripForm form, TravelPreference pref, String raw) {
        String dest = form != null ? normalizeCity(form.destination()) : null;
        Integer days = form != null ? sanitizeDays(form.days()) : null;
        String start = form != null ? trimToNull(form.startDate()) : null;
        String end = form != null ? trimToNull(form.endDate()) : null;
        BigDecimal budget = form != null ? positiveOrNull(form.budgetLimit()) : null;
        String pace = form != null ? trimToNull(form.pace()) : null;
        String lodging = form != null ? trimToNull(form.lodgingTier()) : null;
        String transport = form != null ? trimToNull(form.transport()) : null;
        String companions = form != null ? trimToNull(form.companions()) : null;
        String diet = form != null ? trimToNull(form.diet()) : null;
        Set<String> must = new LinkedHashSet<>();
        if (form != null && form.mustSee() != null) {
            form.mustSee().stream().filter(s -> !blank(s)).forEach(s -> must.add(s.trim()));
        }
        Set<String> avoid = new LinkedHashSet<>();

        if (raw != null && !raw.isBlank()) {
            // 剥离「从XX出发/坐高铁」短语，避免把出发地误当成目的地
            String destText = ORIGIN_PHRASE.matcher(raw).replaceAll("");
            if (blank(dest)) {
                // 「去/到/游/玩 + 地名」常接景点（如 想去西湖 / 想去宽窄巷子），
                // 仅命中已知城市时直接采用，否则优先文本中出现的已知城市，最后才保留为目的地
                Matcher m = CITY.matcher(destText);
                String cityCandidate = null;
                String poiLikeCandidate = null;
                while (m.find()) {
                    String candidate = normalizeCity(m.group(1));
                    if (blank(candidate) || candidate.length() < 2) {
                        continue;
                    }
                    if (CITIES.contains(candidate)) {
                        cityCandidate = candidate;
                        break;
                    }
                    if (poiLikeCandidate == null) {
                        poiLikeCandidate = candidate;
                    }
                }
                if (cityCandidate != null) {
                    dest = cityCandidate;
                } else {
                    for (String city : CITIES) {
                        if (destText.contains(city)) {
                            dest = city;
                            break;
                        }
                    }
                    if (blank(dest)) {
                        dest = poiLikeCandidate;
                    }
                }
            }
            if (days == null) {
                Matcher d = DAYS.matcher(raw);
                if (d.find()) {
                    days = sanitizeDays(parseChineseOrArabicNumber(d.group(1)));
                }
            }
            if (budget == null) {
                Matcher bp = BUDGET_PREFIX.matcher(raw);
                if (bp.find()) {
                    budget = positiveOrNull(new BigDecimal(bp.group(1)));
                }
            }
            if (budget == null) {
                Matcher bs = BUDGET_SUFFIX.matcher(raw);
                if (bs.find()) {
                    budget = positiveOrNull(new BigDecimal(bs.group(1)));
                }
            }
            if (budget == null) {
                Matcher bk = BUDGET_K.matcher(raw);
                if (bk.find()) {
                    Integer k = parseChineseOrArabicNumber(bk.group(1));
                    if (k != null && k >= 1 && k <= 50) {
                        budget = BigDecimal.valueOf(k * 1000L);
                    }
                }
            }
            if (budget == null && (raw.contains("低成本") || raw.contains("穷游") || raw.contains("便宜") || raw.contains("省钱"))) {
                budget = new BigDecimal("2000");
            }
            if (blank(pace)) {
                if (raw.contains("不要太累") || raw.contains("慢节奏") || raw.contains("轻松")
                        || raw.contains("老人") || raw.contains("孩子") || raw.contains("儿童") || raw.contains("亲子")) {
                    pace = "慢节奏";
                } else if (raw.contains("紧凑") || raw.contains("特种兵") || raw.contains("多玩")) {
                    pace = "紧凑";
                }
            }
            if (blank(lodging)) {
                if (raw.contains("低成本") || raw.contains("穷游") || raw.contains("经济") || raw.contains("民宿") || raw.contains("青旅")) {
                    lodging = "经济型";
                } else if (raw.contains("豪华") || raw.contains("五星") || raw.contains("高端")) {
                    lodging = "豪华型";
                }
            }
            if (blank(transport)) {
                if (raw.contains("自驾") || raw.contains("开车")) {
                    transport = "自驾/打车";
                } else if (raw.contains("高铁")) {
                    transport = "高铁+市内交通";
                }
            }
            if (blank(companions)) {
                if (raw.contains("老人") || raw.contains("父母")) {
                    companions = "带老人";
                } else if (raw.contains("孩子") || raw.contains("儿童") || raw.contains("亲子")) {
                    companions = "亲子";
                } else if (raw.contains("独行") || raw.contains("一个人")) {
                    companions = "独行";
                }
            }
            Matcher av = AVOID.matcher(raw);
            while (av.find()) {
                String tok = av.group(1).trim();
                if (!tok.isBlank()) {
                    avoid.add(tok);
                }
            }
            for (String poi : KNOWN_MUST_SEE) {
                if (!raw.contains(poi)) continue;
                if (isNegatedInText(raw, poi) || avoid.stream().anyMatch(a -> a.contains(poi) || poi.contains(a))) {
                    continue;
                }
                // 若已加入更长同义词（如「大熊猫」覆盖「熊猫」），跳过子串防重复
                boolean coveredByLonger = must.stream().anyMatch(existing -> existing.contains(poi));
                if (!coveredByLonger) {
                    must.add(poi);
                }
            }
        }
        if (days == null && start != null && end != null) {
            try {
                long diff = ChronoUnit.DAYS.between(LocalDate.parse(start), LocalDate.parse(end)) + 1;
                if (diff >= 1 && diff <= 14) {
                    days = (int) diff;
                }
            } catch (Exception ignored) {
            }
        }
        if (start == null && days != null) {
            LocalDate base = LocalDate.now().plusDays(7);
            start = base.toString();
            end = base.plusDays(days - 1L).toString();
        }
        return new TripRequest(
                dest, start, end, days, budget,
                nz(companions, pref.companions()),
                nz(pace, pref.pace()),
                nz(lodging, pref.lodgingTier()),
                nz(diet, pref.diet()),
                nz(transport, "公共交通"),
                new ArrayList<>(must),
                new ArrayList<>(avoid),
                false, List.of(), List.of()
        );
    }

    private boolean isNegatedInText(String raw, String poi) {
        return raw.contains("不去" + poi)
                || raw.contains("避开" + poi)
                || raw.contains("别去" + poi)
                || raw.contains("不要去" + poi)
                || raw.contains("不要" + poi);
    }

    public static Integer parseChineseOrArabicNumber(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String t = token.trim();
        try {
            return Integer.parseInt(t);
        } catch (NumberFormatException ignored) {
        }
        return switch (t) {
            case "一" -> 1;
            case "两", "二" -> 2;
            case "三" -> 3;
            case "四" -> 4;
            case "五" -> 5;
            case "六" -> 6;
            case "七" -> 7;
            case "八" -> 8;
            case "九" -> 9;
            case "十" -> 10;
            case "十一" -> 11;
            case "十二" -> 12;
            case "十三" -> 13;
            case "十四" -> 14;
            default -> null;
        };
    }

    /**
     * 表单显式字段优先，LLM 解析结果用于补全和理解自然语言，不覆盖用户手填的硬参数。
     */
    private TripRequest merge(CreateTripForm form, TripRequest base, TripRequest llmReq) {
        String formDest = form == null ? null : normalizeCity(form.destination());
        Integer formDays = form == null ? null : sanitizeDays(form.days());
        BigDecimal formBudget = form == null ? null : positiveOrNull(form.budgetLimit());
        String formPace = form == null ? null : trimToNull(form.pace());
        String formLodging = form == null ? null : trimToNull(form.lodgingTier());
        String formTransport = form == null ? null : trimToNull(form.transport());
        String formCompanions = form == null ? null : trimToNull(form.companions());
        String formDiet = form == null ? null : trimToNull(form.diet());

        Set<String> mergedAvoid = new LinkedHashSet<>();
        if (base.avoid() != null) mergedAvoid.addAll(base.avoid());
        if (llmReq.avoid() != null) llmReq.avoid().stream().filter(s -> !blank(s)).forEach(mergedAvoid::add);

        Set<String> mergedMust = new LinkedHashSet<>();
        if (base.mustSee() != null) mergedMust.addAll(base.mustSee());
        if (llmReq.mustSee() != null) llmReq.mustSee().stream().filter(s -> !blank(s)).forEach(mergedMust::add);
        mergedMust.removeIf(m -> mergedAvoid.stream().anyMatch(a -> a.contains(m) || m.contains(a)));

        BigDecimal llmBudget = positiveOrNull(llmReq.budgetLimit());
        return new TripRequest(
                first(formDest, first(normalizeCity(llmReq.destination()), base.destination())),
                first(form == null ? null : trimToNull(form.startDate()), first(trimToNull(llmReq.startDate()), base.startDate())),
                first(form == null ? null : trimToNull(form.endDate()), first(trimToNull(llmReq.endDate()), base.endDate())),
                formDays != null ? formDays : (sanitizeDays(llmReq.days()) != null ? sanitizeDays(llmReq.days()) : base.days()),
                formBudget != null ? formBudget : (llmBudget != null ? llmBudget : base.budgetLimit()),
                first(formCompanions, first(trimToNull(llmReq.companions()), base.companions())),
                first(formPace, first(trimToNull(llmReq.pace()), base.pace())),
                first(formLodging, first(trimToNull(llmReq.lodgingTier()), base.lodgingTier())),
                first(formDiet, first(trimToNull(llmReq.diet()), base.diet())),
                first(formTransport, first(trimToNull(llmReq.transport()), base.transport())),
                new ArrayList<>(mergedMust),
                new ArrayList<>(mergedAvoid),
                llmReq.slotsComplete(),
                llmReq.missingSlots(),
                llmReq.clarificationQuestions()
        );
    }

    public static String normalizeCity(String city) {
        if (city == null || city.isBlank()) {
            return null;
        }
        String c = city.trim();
        if (c.endsWith("市") && c.length() > 2) {
            c = c.substring(0, c.length() - 1);
        }
        return c;
    }

    private BigDecimal positiveOrNull(BigDecimal v) {
        return v != null && v.compareTo(BigDecimal.ZERO) > 0 ? v : null;
    }

    private Integer sanitizeDays(Integer d) {
        if (d == null || d < 1 || d > 14) {
            return null;
        }
        return d;
    }

    private LocalDate parseDateOrDefault(String s) {
        if (s != null && !s.isBlank()) {
            try {
                return LocalDate.parse(s.trim());
            } catch (Exception ignored) {
            }
        }
        return LocalDate.now().plusDays(7);
    }

    private String trimToNull(String s) {
        return blank(s) ? null : s.trim();
    }

    private boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private String first(String a, String b) {
        return blank(a) ? b : a;
    }

    private String nz(String a, String b) {
        return blank(a) ? b : a;
    }
}
