package com.nmu.tripassistant.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.nmu.tripassistant.admin.AdminController;
import com.nmu.tripassistant.agent.SingleAgentBaseline;
import com.nmu.tripassistant.agent.dto.TravelPreference;
import com.nmu.tripassistant.agent.dto.TripRequest;
import com.nmu.tripassistant.agent.graph.CompiledGraph;
import com.nmu.tripassistant.agent.graph.OverAllState;
import com.nmu.tripassistant.agent.graph.TripPlanningGraphs;
import com.nmu.tripassistant.agent.graph.TripStateKeys;
import com.nmu.tripassistant.agent.llm.StructuredLlm;
import com.nmu.tripassistant.agent.node.IntentRouterNode;
import com.nmu.tripassistant.agent.trace.AgentTraceService;
import com.nmu.tripassistant.agent.trace.AiAgentTrace;
import com.nmu.tripassistant.agent.trace.AiAgentTraceMapper;
import com.nmu.tripassistant.common.exception.BizException;
import com.nmu.tripassistant.guide.entity.PoiGuideFavorite;
import com.nmu.tripassistant.guide.mapper.PoiGuideFavoriteMapper;
import com.nmu.tripassistant.guide.service.FavoriteGuideService;
import com.nmu.tripassistant.trip.dto.CreateTripForm;
import com.nmu.tripassistant.trip.entity.TripPlanVersion;
import com.nmu.tripassistant.trip.entity.TripTaskSession;
import com.nmu.tripassistant.trip.mapper.TripDayItemMapper;
import com.nmu.tripassistant.trip.mapper.TripPlanVersionMapper;
import com.nmu.tripassistant.trip.mapper.TripTaskSessionMapper;
import com.nmu.tripassistant.trip.service.TripTaskService;
import com.nmu.tripassistant.user.entity.SysUser;
import com.nmu.tripassistant.ws.TripProgressHub;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ServiceSecurityTest {

    @BeforeAll
    static void initLambdaCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, TripTaskSession.class);
        TableInfoHelper.initTableInfo(assistant, PoiGuideFavorite.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void acquireRunSlotUsesStatusCasConditionAndRejectsConcurrentExecutionWith409() {
        TripTaskSessionMapper sessionMapper = mock(TripTaskSessionMapper.class);
        when(sessionMapper.update(isNull(), any())).thenReturn(0);

        TripTaskService service = new TripTaskService(
                sessionMapper, mock(TripPlanVersionMapper.class), mock(TripDayItemMapper.class),
                mock(AiAgentTraceMapper.class), mock(TripPlanningGraphs.class),
                mock(SingleAgentBaseline.class), new TripProgressHub(null)
        );

        BizException ex = assertThrows(BizException.class,
                () -> service.acquireRunSlot("task-busy", List.of("READY", "WARN"), null));
        assertEquals(409, ex.getCode());

        ArgumentCaptor<LambdaUpdateWrapper<TripTaskSession>> captor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(sessionMapper).update(isNull(), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertTrue(sql.contains("task_id"), "SQL 必须限定 task_id: " + sql);
        assertTrue(sql.contains("status") && sql.toUpperCase().contains("IN"), "SQL 必须按允许状态做 CAS 抢占: " + sql);
        assertTrue(captor.getValue().getSqlSet().contains("status="), "SQL 必须原子更新 status=PLANNING");
    }

    @Test
    @SuppressWarnings("unchecked")
    void runPatchCatchesPreGraphFailureAndMarksFailedInsteadOfStuckPlanning() {
        TripTaskSessionMapper sessionMapper = mock(TripTaskSessionMapper.class);
        TripPlanVersionMapper versionMapper = mock(TripPlanVersionMapper.class);
        TripProgressHub hub = spy(new TripProgressHub(null));

        TripTaskSession session = new TripTaskSession();
        session.setTaskId("t-corrupt");
        session.setLatestVersion(1);
        when(sessionMapper.selectOne(any())).thenReturn(session);

        TripPlanVersion corruptVer = new TripPlanVersion();
        corruptVer.setVersionNo(1);
        corruptVer.setItineraryJson("{broken-json");
        when(versionMapper.selectOne(any())).thenReturn(corruptVer);

        TripTaskService service = new TripTaskService(
                sessionMapper, versionMapper, mock(TripDayItemMapper.class),
                mock(AiAgentTraceMapper.class), mock(TripPlanningGraphs.class),
                mock(SingleAgentBaseline.class), hub
        );

        service.runPatch("t-corrupt", "第二天换室内馆");

        ArgumentCaptor<LambdaUpdateWrapper<TripTaskSession>> captor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(sessionMapper).update(isNull(), captor.capture());
        assertTrue(captor.getValue().getParamNameValuePairs().containsValue("FAILED"), "前置反序列化异常必须将任务回写 FAILED");
        verify(hub).failed(eq("t-corrupt"), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void deleteTaskUsesAtomicNonPlanningGuard() {
        TripTaskSessionMapper sessionMapper = mock(TripTaskSessionMapper.class);
        TripDayItemMapper itemMapper = mock(TripDayItemMapper.class);
        when(sessionMapper.delete(any())).thenReturn(0);

        TripTaskService service = new TripTaskService(
                sessionMapper, mock(TripPlanVersionMapper.class), itemMapper,
                mock(AiAgentTraceMapper.class), mock(TripPlanningGraphs.class),
                mock(SingleAgentBaseline.class), new TripProgressHub(null)
        );

        BizException ex = assertThrows(BizException.class, () -> service.deleteTask("t-running"));
        assertEquals(409, ex.getCode());
        ArgumentCaptor<LambdaQueryWrapper<TripTaskSession>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(sessionMapper).delete(captor.capture());
        assertTrue(captor.getValue().getSqlSegment().contains("status") && captor.getValue().getParamNameValuePairs().containsValue("PLANNING"));
        verify(itemMapper, never()).delete(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void guideUpdateAndDeleteStrictlyScopeToGuideKindAndValidateCoords() {
        PoiGuideFavoriteMapper mapper = mock(PoiGuideFavoriteMapper.class);
        FavoriteGuideService service = new FavoriteGuideService(mapper);

        // 非法经纬度被拦截
        PoiGuideFavorite badCoords = new PoiGuideFavorite();
        badCoords.setCity("杭州");
        badCoords.setTitle("测试");
        badCoords.setLng(new BigDecimal("250.0"));
        badCoords.setLat(new BigDecimal("30.0"));
        assertEquals(400, assertThrows(BizException.class, () -> service.saveGuide(badCoords)).getCode());

        PoiGuideFavorite halfCoords = new PoiGuideFavorite();
        halfCoords.setCity("杭州");
        halfCoords.setTitle("测试");
        halfCoords.setLng(new BigDecimal("120.1"));
        assertEquals(400, assertThrows(BizException.class, () -> service.saveGuide(halfCoords)).getCode());

        // 更新与删除均必须带 kind = 'GUIDE' 条件
        when(mapper.update(isNull(), any())).thenReturn(0);
        PoiGuideFavorite targetFavoriteId = new PoiGuideFavorite();
        targetFavoriteId.setId(99L);
        targetFavoriteId.setCity("杭州");
        targetFavoriteId.setTitle("试图覆写用户收藏");
        assertEquals(404, assertThrows(BizException.class, () -> service.saveGuide(targetFavoriteId)).getCode());

        ArgumentCaptor<LambdaUpdateWrapper<PoiGuideFavorite>> upCap = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(mapper).update(isNull(), upCap.capture());
        assertTrue(upCap.getValue().getSqlSegment().contains("kind"));
        assertTrue(upCap.getValue().getParamNameValuePairs().containsValue("GUIDE"));

        when(mapper.delete(any())).thenReturn(0);
        assertEquals(404, assertThrows(BizException.class, () -> service.deleteGuide(99L)).getCode());
        ArgumentCaptor<LambdaQueryWrapper<PoiGuideFavorite>> delCap = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper).delete(delCap.capture());
        assertTrue(delCap.getValue().getSqlSegment().contains("kind"));
        assertTrue(delCap.getValue().getParamNameValuePairs().containsValue("GUIDE"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void addFavoriteDeduplicatesByUserAndPoiId() {
        PoiGuideFavoriteMapper mapper = mock(PoiGuideFavoriteMapper.class);
        FavoriteGuideService service = new FavoriteGuideService(mapper);

        PoiGuideFavorite existing = new PoiGuideFavorite();
        existing.setId(7L);
        existing.setKind("FAVORITE");
        existing.setUserId(1L);
        existing.setCity("杭州");
        existing.setTitle("西湖");
        existing.setPoiId("hz-westlake");
        when(mapper.selectOne(any())).thenReturn(existing);

        PoiGuideFavorite req = new PoiGuideFavorite();
        req.setCity("杭州");
        req.setTitle("西湖");
        req.setPoiId("hz-westlake");
        PoiGuideFavorite returned = service.addFavorite(1L, req);

        assertSame(existing, returned);
        verify(mapper, never()).insert(any(PoiGuideFavorite.class));
        ArgumentCaptor<LambdaQueryWrapper<PoiGuideFavorite>> qCap = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper).selectOne(qCap.capture());
        String sql = qCap.getValue().getSqlSegment();
        assertTrue(sql.contains("kind") && sql.contains("poi_id"), "SQL 必须校验 kind 与 poi_id: " + sql);
        assertTrue(qCap.getValue().getParamNameValuePairs().containsValue("FAVORITE"));
        assertTrue(qCap.getValue().getParamNameValuePairs().containsValue("hz-westlake"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void resumeClarifyDoesNotOverwriteNaturalLanguageWithProfileDefaults() {
        TripTaskSessionMapper sessionMapper = mock(TripTaskSessionMapper.class);
        TripPlanningGraphs graphs = mock(TripPlanningGraphs.class);
        CompiledGraph fakeGraph = mock(CompiledGraph.class);
        when(graphs.fullPlan()).thenReturn(fakeGraph);

        ObjectProvider<org.springframework.ai.chat.client.ChatClient.Builder> emptyProvider = mock(ObjectProvider.class);
        when(emptyProvider.getIfAvailable()).thenReturn(null);
        StructuredLlm llm = new StructuredLlm(emptyProvider, "sk-not-configured", true, "deepseek-chat");
        TripProgressHub hub = new TripProgressHub(null);
        IntentRouterNode intentNode = new IntentRouterNode(llm, hub, new AgentTraceService(mock(AiAgentTraceMapper.class)));

        final TripRequest[] capturedReq = new TripRequest[1];
        when(fakeGraph.invoke(any())).thenAnswer(inv -> {
            Map<String, Object> in = inv.getArgument(0);
            OverAllState st = new OverAllState(in);
            Map<String, Object> out = intentNode.apply(st);
            capturedReq[0] = (TripRequest) out.get(TripStateKeys.TRIP_REQUEST);
            st.put(TripStateKeys.ROUTE, "collect");
            return Optional.of(st);
        });

        TripTaskService service = new TripTaskService(
                sessionMapper, mock(TripPlanVersionMapper.class), mock(TripDayItemMapper.class),
                mock(AiAgentTraceMapper.class), graphs, mock(SingleAgentBaseline.class), hub
        );

        SysUser user = new SysUser();
        user.setId(1L);
        // 画像默认是 情侣/适中/舒适型，用户首次纯自然语言提出「带老人慢节奏，住经济型」但缺目的地
        CreateTripForm nlOnlyForm = new CreateTripForm(null, null, null, null, null,
                null, null, null, null, null, null, "预算 3000，带老人慢节奏，住经济型", "MULTI");
        TripTaskSession created = service.create(user, nlOnlyForm, TravelPreference.defaults());

        service.resumeClarify(created, "预算 3000，带老人慢节奏，住经济型\n去杭州玩 3 天");

        assertEquals("杭州", capturedReq[0].destination());
        assertEquals(3, capturedReq[0].days());
        assertEquals("带老人", capturedReq[0].companions(), "澄清续跑不得用画像默认「情侣」覆盖自然语言「带老人」");
        assertEquals("慢节奏", capturedReq[0].pace(), "澄清续跑不得用画像默认「适中」覆盖自然语言「慢节奏」");
        assertEquals("经济型", capturedReq[0].lodgingTier(), "澄清续跑不得用画像默认「舒适型」覆盖自然语言「经济型」");
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminMetricsSlicesOnlyLatestRunTraces() throws Exception {
        AiAgentTrace t1 = trace(1L, "IntentRouter", null);
        AiAgentTrace t2 = trace(2L, "GeoWeatherCollector", "searchPoi");
        AiAgentTrace t3 = trace(3L, "Critic", null);
        AiAgentTrace t4 = trace(4L, "LocalPatch", null);
        AiAgentTrace t5 = trace(5L, "ItineraryPlanner", null);

        Method m = AdminController.class.getDeclaredMethod("sliceLatestRunTraces", List.class);
        m.setAccessible(true);
        List<AiAgentTrace> sliced = (List<AiAgentTrace>) m.invoke(null, List.of(t1, t2, t3, t4, t5));
        assertEquals(2, sliced.size());
        assertEquals("LocalPatch", sliced.get(0).getAgentName());
        assertEquals("ItineraryPlanner", sliced.get(1).getAgentName());
    }

    private AiAgentTrace trace(long id, String agent, String tool) {
        AiAgentTrace t = new AiAgentTrace();
        t.setId(id);
        t.setAgentName(agent);
        t.setToolName(tool);
        return t;
    }
}
