package com.nmu.tripassistant.amap;

import com.fasterxml.jackson.databind.JsonNode;
import com.nmu.tripassistant.agent.dto.PoiCandidate;
import com.nmu.tripassistant.common.util.Jsons;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AmapClientsTest {

    @Test
    void extractPolylineJoinsStepsAndDownsamples() throws Exception {
        String json = """
                {
                  "steps": [
                    {"polyline": "120.1,30.2;120.2,30.3"},
                    {"polyline": "120.3,30.4;120.4,30.5"}
                  ]
                }
                """;
        JsonNode path = Jsons.mapper().readTree(json);
        assertEquals("120.1,30.2;120.2,30.3;120.3,30.4;120.4,30.5", AmapHttpClient.extractPolyline(path));

        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 400; i++) {
            if (i > 0) huge.append(';');
            huge.append("120.").append(i).append(",30.").append(i);
        }
        String sampled = AmapHttpClient.downsamplePolyline(huge.toString(), 100);
        assertEquals(100, sampled.split(";").length);
    }

    @Test
    void detectIndoorRecognizesMuseumsAndTypecodes() {
        assertTrue(AmapHttpClient.detectIndoor("attraction", "浙江省博物馆", "科教文化服务;博物馆", "140100"));
        assertTrue(AmapHttpClient.detectIndoor("attraction", "某文化场所", "其他", "140200"));
        assertFalse(AmapHttpClient.detectIndoor("attraction", "西湖风景区", "风景名胜;公园广场", "110101"));
    }

    @Test
    void parseAndValidateRejectsStatusZeroWithErrorInfo() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> AmapHttpClient.parseAndValidate("{\"status\":\"0\",\"info\":\"INVALID_USER_KEY\",\"infocode\":\"10001\"}", "place/text"));
        assertTrue(ex.getMessage().contains("INVALID_USER_KEY"));
        assertTrue(ex.getMessage().contains("10001"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void liveFailureFallsBackToMockWithoutPollutingLongCache() {
        AmapProperties props = new AmapProperties();
        props.setWebKey("real-test-key");
        AmapClient failingLive = mock(AmapClient.class);
        when(failingLive.searchPoi(anyString(), anyString(), anyString())).thenThrow(new RuntimeException("timeout"));

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenReturn(null);

        AmapFacade facade = new AmapFacade(props, failingLive, redis);
        List<PoiCandidate> result = facade.searchPoi("杭州", "杭州景点", "attraction");

        assertFalse(result.isEmpty(), "应降级返回 Mock 候选");
        verify(ops, never()).set(anyString(), anyString(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void corruptedCacheEntryIsEvictedAndSelfHealedInsteadOfThrowing500() {
        AmapProperties props = new AmapProperties();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenReturn("{corrupted-json");

        AmapFacade facade = new AmapFacade(props, new AmapMockClient(), redis);
        List<PoiCandidate> result = facade.searchPoi("杭州", "杭州景点", "attraction");

        assertFalse(result.isEmpty(), "坏缓存自愈后应正常返回候选");
        verify(redis).delete(anyString());
    }

    @Test
    void mockClientFiltersIndoorAndEconomicHotelsByKeyword() {
        AmapMockClient mockClient = new AmapMockClient();
        List<PoiCandidate> indoor = mockClient.searchPoi("杭州", "博物馆", "attraction");
        assertTrue(indoor.size() >= 3);
        assertTrue(indoor.stream().allMatch(PoiCandidate::indoor));

        List<PoiCandidate> ecoHotels = mockClient.searchPoi("杭州", "经济型酒店", "hotel");
        assertFalse(ecoHotels.isEmpty());
        assertTrue(ecoHotels.stream().allMatch(h -> h.cost() <= 450));
    }
}
