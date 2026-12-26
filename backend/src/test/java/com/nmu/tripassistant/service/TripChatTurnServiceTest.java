package com.nmu.tripassistant.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.nmu.tripassistant.agent.dto.AgentEvent;
import com.nmu.tripassistant.trip.entity.TripChatTurn;
import com.nmu.tripassistant.trip.entity.TripTaskSession;
import com.nmu.tripassistant.trip.mapper.TripChatTurnMapper;
import com.nmu.tripassistant.trip.mapper.TripTaskSessionMapper;
import com.nmu.tripassistant.trip.service.TripChatTurnService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

class TripChatTurnServiceTest {

    private TripChatTurnMapper turnMapper;
    private TripTaskSessionMapper sessionMapper;
    private TripChatTurnService service;

    @BeforeEach
    void setUp() {
        turnMapper = mock(TripChatTurnMapper.class);
        sessionMapper = mock(TripTaskSessionMapper.class);
        service = new TripChatTurnService(turnMapper, sessionMapper, mock(DataSource.class));
    }

    private AgentEvent ev(String type, String agent, String msg, Object payload, String runId, long seq) {
        return new AgentEvent(type, "t-1", agent, null, msg, payload, Instant.now(), runId, seq);
    }

    @Test
    void startTurnAndTerminalEventPersistOnceWithFinalStatus() {
        TripChatTurn row = new TripChatTurn();
        row.setId(10L);
        row.setStatus("RUNNING");
        row.setStartedAt(LocalDateTime.now().minusSeconds(3));
        when(turnMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(turnMapper.selectOne(any(Wrapper.class))).thenReturn(row);

        TripTaskSession session = new TripTaskSession();
        session.setStatus("READY");
        session.setLatestVersion(2);
        when(sessionMapper.selectOne(any(Wrapper.class))).thenReturn(session);

        service.startTurn("t-1", "r-1", "杭州 3 天", "create");
        verify(turnMapper, times(1)).insert(any(TripChatTurn.class));

        service.onEvent(ev("agent.started", "IntentRouter", "解析需求", null, "r-1", 1));
        service.onEvent(ev("plan.ready", "Persist", "v2", null, "r-1", 2));
        // 终态后重复到达的旧事件不得重复触发终态写库
        service.onEvent(ev("plan.ready", "Persist", "v2", null, "r-1", 3));

        verify(turnMapper, times(1)).update(isNull(), any(Wrapper.class));
    }

    @Test
    void alreadyFinishedTurnIsNotOverwrittenByLateEvents() {
        TripChatTurn row = new TripChatTurn();
        row.setId(11L);
        row.setStatus("READY");
        when(turnMapper.selectOne(any(Wrapper.class))).thenReturn(row);

        service.onEvent(ev("plan.ready", "Persist", "v1", null, "r-late", 5));
        verify(turnMapper, never()).update(isNull(), any(Wrapper.class));
        verify(turnMapper, never()).insert(any(TripChatTurn.class));
    }

    @Test
    void mapperFailureNeverPropagatesToGraphExecution() {
        when(turnMapper.selectCount(any(Wrapper.class))).thenThrow(new RuntimeException("db down"));
        assertDoesNotThrow(() -> service.startTurn("t-1", "r-err", "测试", "create"));
        assertDoesNotThrow(() -> service.onEvent(ev("tool.called", "GeoWeatherCollector", "杭州", null, "r-err", 1)));
        verify(turnMapper, never()).insert(any(TripChatTurn.class));
    }
}
