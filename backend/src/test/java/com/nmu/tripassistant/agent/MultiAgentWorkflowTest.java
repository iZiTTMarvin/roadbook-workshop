package com.nmu.tripassistant.agent;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.nmu.tripassistant.agent.dto.BudgetBreakdown;
import com.nmu.tripassistant.agent.dto.Critique;
import com.nmu.tripassistant.agent.dto.ItineraryItem;
import com.nmu.tripassistant.agent.dto.PatchIntent;
import com.nmu.tripassistant.agent.dto.TravelPreference;
import com.nmu.tripassistant.agent.dto.TripRequest;
import com.nmu.tripassistant.agent.graph.OverAllState;
import com.nmu.tripassistant.agent.graph.TripPlanningGraphs;
import com.nmu.tripassistant.agent.graph.TripStateKeys;
import com.nmu.tripassistant.agent.llm.StructuredLlm;
import com.nmu.tripassistant.agent.node.BudgetNode;
import com.nmu.tripassistant.agent.node.CollectorNode;
import com.nmu.tripassistant.agent.node.CriticNode;
import com.nmu.tripassistant.agent.node.IntentRouterNode;
import com.nmu.tripassistant.agent.node.LocalPatchNode;
import com.nmu.tripassistant.agent.node.PersistNode;
import com.nmu.tripassistant.agent.node.PlannerNode;
import com.nmu.tripassistant.agent.trace.AgentTraceService;
import com.nmu.tripassistant.agent.trace.AiAgentTraceMapper;
import com.nmu.tripassistant.amap.AmapFacade;
import com.nmu.tripassistant.amap.AmapProperties;
import com.nmu.tripassistant.amap.AmapRateLimiter;
import com.nmu.tripassistant.amap.AmapTools;
import com.nmu.tripassistant.guide.entity.PoiGuideFavorite;
import com.nmu.tripassistant.guide.mapper.PoiGuideFavoriteMapper;
import com.nmu.tripassistant.trip.dto.CreateTripForm;
import com.nmu.tripassistant.trip.entity.TripTaskSession;
import com.nmu.tripassistant.trip.mapper.TripDayItemMapper;
import com.nmu.tripassistant.trip.mapper.TripPlanVersionMapper;
import com.nmu.tripassistant.trip.mapper.TripTaskSessionMapper;
import com.nmu.tripassistant.ws.TripProgressHub;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

class MultiAgentWorkflowTest {

    private TripPlanningGraphs graphs;
    private SingleAgentBaseline baseline;
    private TripTaskSessionMapper sessionMapper;
    private TripPlanVersionMapper versionMapper;
    private TripDayItemMapper itemMapper;
    private PoiGuideFavoriteMapper guideMapper;
    private TripProgressHub hub;
    private AgentTraceService traces;
    private AmapTools amapTools;

    @BeforeAll
    static void initMyBatisLambdaCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, TripTaskSession.class);
        TableInfoHelper.initTableInfo(assistant, PoiGuideFavorite.class);
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<org.springframework.ai.chat.client.ChatClient.Builder> emptyProvider = mock(ObjectProvider.class);
        when(emptyProvider.getIfAvailable()).thenReturn(null);
        StructuredLlm llm = new StructuredLlm(emptyProvider, "sk-not-configured", true, "deepseek-chat");

        sessionMapper = mock(TripTaskSessionMapper.class);
        versionMapper = mock(TripPlanVersionMapper.class);
        itemMapper = mock(TripDayItemMapper.class);
        guideMapper = mock(PoiGuideFavoriteMapper.class);
        AiAgentTraceMapper traceMapper = mock(AiAgentTraceMapper.class);

        when(guideMapper.selectList(any())).thenAnswer(inv -> {
            PoiGuideFavorite g = new PoiGuideFavorite();
            g.setId(1L);
            g.setKind("GUIDE");
            g.setCity("杭州");
            g.setTitle("西湖晨游贴士");
            g.setContent("清晨沿苏堤步行避开团客");
            return List.of(g);
        });

        hub = spy(new TripProgressHub(null));
        traces = new AgentTraceService(traceMapper);
        AmapProperties props = new AmapProperties();
        AmapRateLimiter limiter = new AmapRateLimiter(null, props);
        AmapFacade amapFacade = new AmapFacade(props, limiter, null);
        amapTools = new AmapTools(amapFacade, traces, hub);

        IntentRouterNode intent = new IntentRouterNode(llm, hub, traces);
        CollectorNode collector = new CollectorNode(amapTools, guideMapper, hub, traces);
        PlannerNode planner = new PlannerNode(amapTools, llm, hub, traces);
        BudgetNode budget = new BudgetNode(hub, traces);
        CriticNode critic = new CriticNode(hub, traces);
        PersistNode persist = new PersistNode(sessionMapper, versionMapper, itemMapper, hub);
        LocalPatchNode patch = new LocalPatchNode(llm, hub, traces);

        graphs = new TripPlanningGraphs(intent, collector, planner, budget, critic, persist, patch);
        baseline = new SingleAgentBaseline(llm, intent, persist, hub, traces);
    }

    private void stubSession(String taskId, int latestVersion) {
        TripTaskSession s = new TripTaskSession();
        s.setId(100L);
        s.setTaskId(taskId);
        s.setUserId(1L);
        s.setLatestVersion(latestVersion);
        when(sessionMapper.selectOne(any())).thenReturn(s);
    }

    @Test
    void f2_missingDestinationAndDaysTriggersClarify() {
        Map<String, Object> input = new HashMap<>();
        input.put(TripStateKeys.TASK_ID, "t-clarify");
        input.put(TripStateKeys.RAW_INPUT, "预算 3000 想轻松旅游");
        input.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());

        OverAllState out = graphs.fullPlan().invoke(input).orElseThrow();
        assertEquals("clarify", out.str(TripStateKeys.ROUTE));
        TripRequest req = out.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElseThrow();
        assertFalse(req.slotsComplete());
        assertTrue(req.missingSlots().contains("destination"));
        assertTrue(req.missingSlots().contains("days"));
    }

    @Test
    void intentRouterAvoidsOriginYearAndNegatedPoiFalsePositives() {
        stubSession("t-intent", 0);
        Map<String, Object> input = new HashMap<>();
        input.put(TripStateKeys.TASK_ID, "t-intent");
        input.put(TripStateKeys.RAW_INPUT, "2026年5月从杭州坐G1234高铁去西安玩3天，预算5000，别去城墙");
        input.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());

        OverAllState out = graphs.fullPlan().invoke(input).orElseThrow();
        TripRequest req = out.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElseThrow();

        assertEquals("西安", req.destination(), "出发地杭州不得覆盖目的地西安");
        assertEquals(3, req.days());
        assertEquals(new BigDecimal("5000"), req.budgetLimit(), "年份 2026 或车次 1234 不得抢跑预算 5000");
        assertTrue(req.avoid().contains("城墙"));
        assertFalse(req.mustSee().contains("城墙"), "「别去城墙」不得同时加入 mustSee");

        // 覆盖纯中文「从A去B / 从A飞B / 从A到B」不贪婪吞掉目的地
        for (String[] pair : new String[][]{
                {"从杭州去西安玩3天", "西安"},
                {"从北京飞杭州玩3天", "杭州"},
                {"从上海到成都3天", "成都"}
        }) {
            Map<String, Object> in = new HashMap<>();
            in.put(TripStateKeys.TASK_ID, "t-origin");
            in.put(TripStateKeys.RAW_INPUT, pair[0]);
            in.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());
            OverAllState r = graphs.fullPlan().invoke(in).orElseThrow();
            assertEquals(pair[1], r.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElseThrow().destination(),
                    "输入「" + pair[0] + "」应正确解析目的地");
        }
    }

    @Test
    void intentDestinationPrefersKnownCityOverAttractionPhrase() {
        stubSession("t-dest", 0);
        for (String[] pair : new String[][]{
                {"杭州 3 天，慢节奏，预算 5000，想去西湖和灵隐寺", "杭州"},
                {"成都 3 天，想去宽窄巷子，预算 4000", "成都"},
                {"西安两日游，必须去兵马俑，预算 3000", "西安"},
                {"想去西湖玩 2 天", "西湖"}
        }) {
            Map<String, Object> in = new HashMap<>();
            in.put(TripStateKeys.TASK_ID, "t-dest");
            in.put(TripStateKeys.RAW_INPUT, pair[0]);
            in.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());
            OverAllState out = graphs.fullPlan().invoke(in).orElseThrow();
            assertEquals(pair[1], out.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElseThrow().destination(),
                    "输入「" + pair[0] + "」应解析目的地为 " + pair[1]);
        }
    }

    @Test
    void chengduPandaExampleProducesNoDuplicateAttractionsAcrossDays() {
        stubSession("t-cd", 0);
        Map<String, Object> input = new HashMap<>();
        input.put(TripStateKeys.TASK_ID, "t-cd");
        input.put(TripStateKeys.RAW_INPUT, "去成都玩 3 天，想看大熊猫，不要太累");
        input.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());

        OverAllState out = graphs.fullPlan().invoke(input).orElseThrow();
        ItineraryItem.Draft draft = out.value(TripStateKeys.ITINERARY, ItineraryItem.Draft.class).orElseThrow();
        Critique critique = out.value(TripStateKeys.CRITIQUE, Critique.class).orElseThrow();

        List<String> allAttrNames = draft.days().stream()
                .flatMap(d -> d.items().stream())
                .filter(i -> "attraction".equals(i.type()))
                .map(ItineraryItem::name)
                .toList();
        assertEquals(allAttrNames.size(), Set.copyOf(allAttrNames).size(), "行程中存在跨天重复景点: " + allAttrNames);
        assertTrue(allAttrNames.stream().anyMatch(n -> n.contains("熊猫")));
        assertTrue(critique.passed(), "成都示例应无重复且通过质检: " + critique.issues());
    }

    @Test
    void f3_f4_hangzhouThreeDaySlowPacePassesRainyIndoorAndDedupsFood() {
        stubSession("t-hz3", 0);
        CreateTripForm form = new CreateTripForm("杭州", null, null, 3, new BigDecimal("5000"),
                "情侣", "慢节奏", "舒适型", "无忌口", "公共交通", List.of("西湖", "灵隐寺"),
                "杭州 3 天，慢节奏，预算 5000，想去西湖和灵隐寺", "MULTI");

        Map<String, Object> input = new HashMap<>();
        input.put(TripStateKeys.TASK_ID, "t-hz3");
        input.put(TripStateKeys.FORM, form);
        input.put(TripStateKeys.RAW_INPUT, form.naturalLanguage());
        input.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());
        input.put(TripStateKeys.REVISION_ROUND, 0);

        OverAllState out = graphs.fullPlan().invoke(input).orElseThrow();
        ItineraryItem.Draft draft = out.value(TripStateKeys.ITINERARY, ItineraryItem.Draft.class).orElseThrow();
        Critique critique = out.value(TripStateKeys.CRITIQUE, Critique.class).orElseThrow();
        BudgetBreakdown budget = out.value(TripStateKeys.BUDGET, BudgetBreakdown.class).orElseThrow();

        assertEquals(3, draft.days().size());
        assertTrue(critique.passed(), "issues: " + critique.issues());
        assertEquals(critique.poiTotal(), critique.poiVerified());
        assertFalse(budget.overBudget());
        assertFalse(draft.cityTips().isEmpty());

        ItineraryItem.DayPlan day2 = draft.days().get(1);
        List<ItineraryItem> day2Attrs = day2.items().stream().filter(i -> "attraction".equals(i.type())).toList();
        assertEquals(2, day2Attrs.size());
        assertTrue(day2Attrs.stream().allMatch(i -> Boolean.TRUE.equals(i.indoor())));
        assertTrue(draft.days().get(2).items().stream().noneMatch(i -> "hotel".equals(i.type())));

        Set<String> distinctFoods = draft.days().stream()
                .flatMap(d -> d.items().stream())
                .filter(i -> "food".equals(i.type()))
                .map(ItineraryItem::name)
                .collect(Collectors.toSet());
        assertTrue(distinctFoods.size() >= 4);
    }

    @Test
    void f5_overBudgetTriggersCriticReflectionAndConvergesWithinBudget() {
        stubSession("t-budget", 0);
        CreateTripForm form = new CreateTripForm("杭州", null, null, 3, new BigDecimal("1500"),
                "情侣", "慢节奏", "豪华型", "无忌口", "公共交通", List.of(),
                "杭州 3 天，慢节奏，预算 1500", "MULTI");

        Map<String, Object> input = new HashMap<>();
        input.put(TripStateKeys.TASK_ID, "t-budget");
        input.put(TripStateKeys.FORM, form);
        input.put(TripStateKeys.RAW_INPUT, form.naturalLanguage());
        input.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());
        input.put(TripStateKeys.REVISION_ROUND, 0);

        OverAllState out = graphs.fullPlan().invoke(input).orElseThrow();
        Critique critique = out.value(TripStateKeys.CRITIQUE, Critique.class).orElseThrow();
        BudgetBreakdown budget = out.value(TripStateKeys.BUDGET, BudgetBreakdown.class).orElseThrow();

        assertTrue(out.intValue(TripStateKeys.REVISION_ROUND, 0) >= 1);
        assertTrue(critique.passed(), "回流降档后应满足预算约束，实际 issues=" + critique.issues());
        assertFalse(budget.overBudget());
        assertTrue(budget.total().compareTo(new BigDecimal("1500")) <= 0);
    }

    @Test
    void f6_localPatchSupportsChineseDayNumberAndSpecificMuseumNames() {
        stubSession("t-patch", 0);
        CreateTripForm form = new CreateTripForm("北京", null, null, 3, new BigDecimal("5000"),
                "情侣", "慢节奏", "舒适型", "无忌口", "公共交通", List.of(),
                "北京 3 天，慢节奏，预算 5000", "MULTI");

        Map<String, Object> initInput = new HashMap<>();
        initInput.put(TripStateKeys.TASK_ID, "t-patch");
        initInput.put(TripStateKeys.FORM, form);
        initInput.put(TripStateKeys.RAW_INPUT, form.naturalLanguage());
        initInput.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());
        initInput.put(TripStateKeys.REVISION_ROUND, 0);

        OverAllState v1State = graphs.fullPlan().invoke(initInput).orElseThrow();
        ItineraryItem.Draft v1 = v1State.value(TripStateKeys.ITINERARY, ItineraryItem.Draft.class).orElseThrow();
        TripRequest v1Req = v1State.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElseThrow();

        stubSession("t-patch", 1);
        Map<String, Object> patchInput = new HashMap<>();
        patchInput.put(TripStateKeys.TASK_ID, "t-patch");
        patchInput.put(TripStateKeys.PATCH, "第二天换成室内馆，加上中国美术馆");
        patchInput.put(TripStateKeys.RAW_INPUT, "第二天换成室内馆，加上中国美术馆");
        patchInput.put(TripStateKeys.EXISTING_ITINERARY, v1);
        patchInput.put(TripStateKeys.TRIP_REQUEST, v1Req);
        patchInput.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());

        OverAllState v2State = graphs.localPatch().invoke(patchInput).orElseThrow();
        PatchIntent intent = v2State.value(TripStateKeys.PATCH_INTENT, PatchIntent.class).orElseThrow();
        ItineraryItem.Draft v2 = v2State.value(TripStateKeys.ITINERARY, ItineraryItem.Draft.class).orElseThrow();
        Critique critique = v2State.value(TripStateKeys.CRITIQUE, Critique.class).orElseThrow();

        assertEquals(List.of(2), intent.affectedDays());
        assertTrue(Boolean.TRUE.equals(intent.preferIndoor()));
        assertTrue(intent.addMustSee().contains("中国美术馆"), "具体馆名「中国美术馆」不得被停用词误杀");
        assertEquals(3, v2.days().size());
        assertEquals(v1.days().get(0), v2.days().get(0));
        assertEquals(v1.days().get(2), v2.days().get(2));

        List<ItineraryItem> v2Day2Attrs = v2.days().get(1).items().stream()
                .filter(i -> "attraction".equals(i.type())).toList();
        assertTrue(v2Day2Attrs.stream().anyMatch(i -> i.name().contains("中国美术馆")), "第 2 天应包含新增室内馆中国美术馆: " + v2Day2Attrs);
        assertTrue(v2Day2Attrs.stream().allMatch(i -> Boolean.TRUE.equals(i.indoor())));
        assertNotEquals(v1.days().get(1).items(), v2.days().get(1).items());
        assertTrue(critique.passed(), "微调后应通过质检: " + critique.issues());
    }

    @Test
    void partialPacePatchOnlyChecksAffectedDayForSlowLimit() {
        stubSession("t-pace", 0);
        CreateTripForm form = new CreateTripForm("杭州", null, null, 3, new BigDecimal("5000"),
                "情侣", "紧凑", "舒适型", "无忌口", "公共交通", List.of(),
                "杭州 3 天，紧凑，预算 5000", "MULTI");
        Map<String, Object> initInput = new HashMap<>();
        initInput.put(TripStateKeys.TASK_ID, "t-pace");
        initInput.put(TripStateKeys.FORM, form);
        initInput.put(TripStateKeys.RAW_INPUT, form.naturalLanguage());
        initInput.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());
        initInput.put(TripStateKeys.REVISION_ROUND, 0);

        OverAllState v1State = graphs.fullPlan().invoke(initInput).orElseThrow();
        ItineraryItem.Draft v1 = v1State.value(TripStateKeys.ITINERARY, ItineraryItem.Draft.class).orElseThrow();
        TripRequest v1Req = v1State.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElseThrow();
        assertEquals(3, v1.days().stream()
                .filter(d -> d.items().stream().filter(i -> "attraction".equals(i.type())).count() > 2)
                .count(), "紧凑行程应每天 3 个景点");

        stubSession("t-pace", 1);
        Map<String, Object> patchInput = new HashMap<>();
        patchInput.put(TripStateKeys.TASK_ID, "t-pace");
        patchInput.put(TripStateKeys.PATCH, "第三天轻松一点");
        patchInput.put(TripStateKeys.RAW_INPUT, "第三天轻松一点");
        patchInput.put(TripStateKeys.EXISTING_ITINERARY, v1);
        patchInput.put(TripStateKeys.TRIP_REQUEST, v1Req);
        patchInput.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());

        OverAllState v2State = graphs.localPatch().invoke(patchInput).orElseThrow();
        PatchIntent intent = v2State.value(TripStateKeys.PATCH_INTENT, PatchIntent.class).orElseThrow();
        ItineraryItem.Draft v2 = v2State.value(TripStateKeys.ITINERARY, ItineraryItem.Draft.class).orElseThrow();
        Critique critique = v2State.value(TripStateKeys.CRITIQUE, Critique.class).orElseThrow();

        assertEquals(List.of(3), intent.affectedDays());
        assertTrue(critique.passed(), "局部放慢只约束受影响日，不得误报锁定日: " + critique.issues());
        assertEquals(v1.days().get(0), v2.days().get(0));
        assertEquals(v1.days().get(1), v2.days().get(1));
        long day3Attrs = v2.days().get(2).items().stream()
                .filter(i -> "attraction".equals(i.type())).count();
        assertTrue(day3Attrs <= 2, "第三天应降到慢节奏上限 2 个景点: " + day3Attrs);
    }

    @Test
    void raisingBudgetPatchRestoresComfortHotelInsteadOfStayingInEconomyMode() {
        stubSession("t-raise", 0);
        CreateTripForm form = new CreateTripForm("杭州", null, null, 3, new BigDecimal("1400"),
                "情侣", "慢节奏", "舒适型", "无忌口", "公共交通", List.of(),
                "杭州 3 天，慢节奏，预算 1400", "MULTI");
        Map<String, Object> initInput = new HashMap<>();
        initInput.put(TripStateKeys.TASK_ID, "t-raise");
        initInput.put(TripStateKeys.FORM, form);
        initInput.put(TripStateKeys.RAW_INPUT, form.naturalLanguage());
        initInput.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());
        initInput.put(TripStateKeys.REVISION_ROUND, 0);

        OverAllState v1State = graphs.fullPlan().invoke(initInput).orElseThrow();
        ItineraryItem.Draft v1 = v1State.value(TripStateKeys.ITINERARY, ItineraryItem.Draft.class).orElseThrow();
        TripRequest v1Req = v1State.value(TripStateKeys.TRIP_REQUEST, TripRequest.class).orElseThrow();
        BigDecimal v1Hotel = firstHotelCost(v1);
        assertEquals(0, v1Hotel.compareTo(BigDecimal.valueOf(280)), "预算 1400 回流后应降为经济酒店 280");

        stubSession("t-raise", 1);
        Map<String, Object> patchInput = new HashMap<>();
        patchInput.put(TripStateKeys.TASK_ID, "t-raise");
        patchInput.put(TripStateKeys.PATCH, "预算 5000");
        patchInput.put(TripStateKeys.RAW_INPUT, "预算 5000");
        patchInput.put(TripStateKeys.EXISTING_ITINERARY, v1);
        patchInput.put(TripStateKeys.TRIP_REQUEST, v1Req);
        patchInput.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());

        OverAllState v2State = graphs.localPatch().invoke(patchInput).orElseThrow();
        ItineraryItem.Draft v2 = v2State.value(TripStateKeys.ITINERARY, ItineraryItem.Draft.class).orElseThrow();
        Critique critique = v2State.value(TripStateKeys.CRITIQUE, Critique.class).orElseThrow();
        BudgetBreakdown budget = v2State.value(TripStateKeys.BUDGET, BudgetBreakdown.class).orElseThrow();

        assertTrue(critique.passed(), "调高预算后应通过质检: " + critique.issues());
        assertTrue(budget.total().compareTo(new BigDecimal("5000")) <= 0);
        assertEquals(0, firstHotelCost(v2).compareTo(BigDecimal.valueOf(520)),
                "调高预算后应恢复舒适型酒店，而不是继续省钱模式");
    }

    private BigDecimal firstHotelCost(ItineraryItem.Draft draft) {
        return draft.days().stream()
                .flatMap(d -> d.items().stream())
                .filter(i -> "hotel".equals(i.type()))
                .map(ItineraryItem::cost)
                .findFirst()
                .orElse(BigDecimal.ZERO);
    }

    @Test
    void llmPlannerPathDedupesAcrossDaysRejectsInvalidHotelAndTracksSingleBaselineLodging() {
        StructuredLlm mockLlm = mock(StructuredLlm.class);
        when(mockLlm.enabled()).thenReturn(true);

        // 模拟 LLM 在第 2 天故意重复第 1 天的 hz-westlake，并错把景点 hz-hefang 填成 hotelId
        PlannerNode.LlmPlanSpec spec = new PlannerNode.LlmPlanSpec(
                "LLM生成",
                List.of(
                        new PlannerNode.LlmDayPick(1, "西湖日", List.of("hz-westlake", "hz-lingyin"), List.of("hz-food-zhiweiguan"), "hz-hefang"),
                        new PlannerNode.LlmDayPick(2, "展馆日", List.of("hz-westlake", "hz-zhejiang-museum"), List.of("hz-food-xinbailu"), null)
                )
        );
        when(mockLlm.generateWithUsage(eq(PlannerNode.LlmPlanSpec.class), anyString(), anyString()))
                .thenReturn(new StructuredLlm.LlmResult<>(spec, 640));

        PlannerNode llmPlanner = new PlannerNode(amapTools, mockLlm, hub, traces);
        CollectorNode collector = new CollectorNode(amapTools, guideMapper, hub, traces);
        TripRequest req = new TripRequest("杭州", "2026-05-01", "2026-05-02", 2, new BigDecimal("5000"),
                "情侣", "慢节奏", "舒适型", "无忌口", "公共交通", List.of(), List.of(), true, List.of(), List.of());

        OverAllState state = new OverAllState(Map.of(TripStateKeys.TASK_ID, "t-llm", TripStateKeys.TRIP_REQUEST, req));
        collector.apply(state).forEach(state::put);
        llmPlanner.apply(state).forEach(state::put);

        ItineraryItem.Draft draft = state.value(TripStateKeys.ITINERARY, ItineraryItem.Draft.class).orElseThrow();
        // Day 1 错填景点为 hotelId 应被类型校验拒掉
        assertTrue(draft.days().get(0).items().stream().noneMatch(i -> "入住".equals(i.timeSlot())));
        // Day 2 重复的 hz-westlake 应被跨天去重剔除，仅保留 hz-zhejiang-museum
        List<String> day2Ids = draft.days().get(1).items().stream()
                .filter(i -> "attraction".equals(i.type())).map(ItineraryItem::poiId).toList();
        assertEquals(List.of("hz-zhejiang-museum"), day2Ids);

        // 验证 SingleAgentBaseline 在 LLM 漏排酒店时自动按均价补齐住宿估算以保持对比公平
        stubSession("t-s-llm", 0);
        ItineraryItem.Draft llmSingleDraft = new ItineraryItem.Draft("杭州", List.of(
                new ItineraryItem.DayPlan(1, "2026-05-01", "D1", "晴", List.of(new ItineraryItem("西湖", "attraction", null, null, null, "上午", 120, BigDecimal.ZERO, "", null))),
                new ItineraryItem.DayPlan(2, "2026-05-02", "D2", "晴", List.of(new ItineraryItem("灵隐寺", "attraction", null, null, null, "上午", 120, BigDecimal.valueOf(75), "", null)))
        ), "单智能体LLM", List.of());
        when(mockLlm.generateWithUsage(eq(ItineraryItem.Draft.class), anyString(), anyString()))
                .thenReturn(new StructuredLlm.LlmResult<>(llmSingleDraft, 420));
        when(mockLlm.generateWithUsage(eq(TripRequest.class), anyString(), anyString()))
                .thenReturn(new StructuredLlm.LlmResult<>(req, 150));

        SingleAgentBaseline llmBaseline = new SingleAgentBaseline(
                mockLlm,
                new IntentRouterNode(mockLlm, hub, traces),
                new PersistNode(sessionMapper, versionMapper, itemMapper, hub),
                hub, traces
        );
        OverAllState singleOut = llmBaseline.run(new OverAllState(Map.of(
                TripStateKeys.TASK_ID, "t-s-llm",
                TripStateKeys.RAW_INPUT, "杭州2天",
                TripStateKeys.PREFERENCE, TravelPreference.defaults()
        )));
        BudgetBreakdown singleBudget = singleOut.value(TripStateKeys.BUDGET, BudgetBreakdown.class).orElseThrow();
        assertTrue(singleBudget.lodging().compareTo(BigDecimal.ZERO) > 0, "多日单智能体 LLM 漏排酒店时必须补齐合理住宿估算");
    }

    @Test
    void singleAgentBaselineHasZeroVerifiedPoiAndEmitsFinishBeforeReady() {
        stubSession("t-single", 0);
        CreateTripForm form = new CreateTripForm("杭州", null, null, 2, new BigDecimal("3000"),
                null, null, null, null, null, List.of(), "杭州 2 天", "SINGLE");
        Map<String, Object> input = new HashMap<>();
        input.put(TripStateKeys.TASK_ID, "t-single");
        input.put(TripStateKeys.FORM, form);
        input.put(TripStateKeys.RAW_INPUT, form.naturalLanguage());
        input.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());

        OverAllState out = baseline.run(new OverAllState(input));
        Critique critique = out.value(TripStateKeys.CRITIQUE, Critique.class).orElseThrow();
        assertFalse(critique.passed());
        assertEquals(0, critique.poiVerified());
        assertTrue(critique.poiTotal() > 0);

        InOrder order = inOrder(hub);
        order.verify(hub).finished(eq("t-single"), eq("SingleAgent"), any());
        order.verify(hub).ready(eq("t-single"), any());
    }

    @Test
    void extendedCityWorksAndUnknownCityIsFlaggedByCritic() {
        stubSession("t-cq", 0);
        Map<String, Object> cq = new HashMap<>();
        cq.put(TripStateKeys.TASK_ID, "t-cq");
        cq.put(TripStateKeys.RAW_INPUT, "去重庆玩 2 天，预算 3000");
        cq.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());
        OverAllState cqOut = graphs.fullPlan().invoke(cq).orElseThrow();
        assertTrue(cqOut.value(TripStateKeys.CRITIQUE, Critique.class).orElseThrow().passed());

        stubSession("t-unknown", 0);
        CreateTripForm unknownForm = new CreateTripForm("火星城", null, null, 2, new BigDecimal("3000"),
                null, null, null, null, null, List.of(), "去火星城玩2天", "MULTI");
        Map<String, Object> uk = new HashMap<>();
        uk.put(TripStateKeys.TASK_ID, "t-unknown");
        uk.put(TripStateKeys.FORM, unknownForm);
        uk.put(TripStateKeys.RAW_INPUT, unknownForm.naturalLanguage());
        uk.put(TripStateKeys.PREFERENCE, TravelPreference.defaults());
        OverAllState ukOut = graphs.fullPlan().invoke(uk).orElseThrow();
        Critique ukCrit = ukOut.value(TripStateKeys.CRITIQUE, Critique.class).orElseThrow();
        assertFalse(ukCrit.passed());
    }
}
