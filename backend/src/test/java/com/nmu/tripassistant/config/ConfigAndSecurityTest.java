package com.nmu.tripassistant.config;

import cn.dev33.satoken.stp.StpUtil;
import com.nmu.tripassistant.agent.llm.StructuredLlm;
import com.nmu.tripassistant.trip.entity.TripTaskSession;
import com.nmu.tripassistant.trip.mapper.TripTaskSessionMapper;
import com.nmu.tripassistant.user.entity.SysUser;
import com.nmu.tripassistant.user.mapper.SysUserMapper;
import com.nmu.tripassistant.ws.AuthHandshakeInterceptor;
import com.nmu.tripassistant.ws.TripProgressHub;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.boot.SpringApplication;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConfigAndSecurityTest {

    @Test
    void baseUrlPostProcessorNormalizesEnvAndRespectsCustomCompletionsPath() {
        OpenAiBaseUrlPostProcessor processor = new OpenAiBaseUrlPostProcessor();
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.ai.openai.base-url", "https://dashscope.aliyuncs.com/compatible-mode/v1/")
                .withProperty("spring.ai.openai.chat.base-url", "https://api.deepseek.com/v1");
        processor.postProcessEnvironment(env, new SpringApplication());
        assertEquals("https://dashscope.aliyuncs.com/compatible-mode", env.getProperty("spring.ai.openai.base-url"));
        assertEquals("https://api.deepseek.com", env.getProperty("spring.ai.openai.chat.base-url"));

        // 当用户显式配置了非 /v1 开头的自定义 completions-path 时，不应强行剥离 base-url
        MockEnvironment customEnv = new MockEnvironment()
                .withProperty("spring.ai.openai.base-url", "https://proxy.example.com/v1")
                .withProperty("spring.ai.openai.chat.completions-path", "/chat/completions");
        processor.postProcessEnvironment(customEnv, new SpringApplication());
        assertEquals("https://proxy.example.com/v1", customEnv.getProperty("spring.ai.openai.base-url"));
    }

    @Test
    void structuredLlmRejectsPlaceholderKeysAndStripsMarkdownFences() {
        assertFalse(StructuredLlm.isValidKey(null));
        assertFalse(StructuredLlm.isValidKey(""));
        assertFalse(StructuredLlm.isValidKey("sk-not-configured"));
        assertFalse(StructuredLlm.isValidKey("sk-your-key"));
        assertTrue(StructuredLlm.isValidKey("sk-live-abc123456"));

        String raw = "好的，结果如下：\n```json\n{\"a\":1}\n```\n祝旅途愉快";
        assertEquals("{\"a\":1}", StructuredLlm.stripFence(raw));
    }

    @Test
    void progressHubIsolatesRunsAndHandlesConcurrentLifecycleSafely() throws Exception {
        TripProgressHub hub = new TripProgressHub(null);
        WebSocketSession ws = mock(WebSocketSession.class);
        when(ws.isOpen()).thenReturn(true);
        List<String> received = new ArrayList<>();
        doAnswer(inv -> {
            TextMessage m = inv.getArgument(0);
            synchronized (received) {
                received.add(m.getPayload());
            }
            return null;
        }).when(ws).sendMessage(any(TextMessage.class));

        String run1 = hub.beginRun("t1");
        hub.register("t1", ws);
        hub.started("t1", "IntentRouter", "run1");
        String run2 = hub.beginRun("t1");
        hub.started("t1", "LocalPatch", "run2");

        assertNotEquals(run1, run2);
        assertEquals(2, received.size());
        assertTrue(received.get(0).contains("\"runId\":\"" + run1 + "\""));
        assertTrue(received.get(1).contains("\"runId\":\"" + run2 + "\""));

        hub.unregister("t1", ws);
        hub.finished("t1", "LocalPatch", "after-unregister");
        assertEquals(2, received.size());

        // 并发压力：多线程同时 register/emit/unregister/beginRun 无异常
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch latch = new CountDownLatch(8);
        AtomicInteger errors = new AtomicInteger();
        for (int t = 0; t < 8; t++) {
            final int id = t;
            pool.submit(() -> {
                try {
                    for (int i = 0; i < 40; i++) {
                        WebSocketSession s = mock(WebSocketSession.class);
                        when(s.isOpen()).thenReturn(false);
                        hub.register("hot-task", s);
                        if (i % 5 == 0) hub.beginRun("hot-task");
                        hub.started("hot-task", "Agent" + id, "msg" + i);
                        hub.unregister("hot-task", s);
                    }
                } catch (Throwable ex) {
                    errors.incrementAndGet();
                } finally {
                    latch.countDown();
                }
            });
        }
        assertTrue(latch.await(10, TimeUnit.SECONDS));
        pool.shutdownNow();
        assertEquals(0, errors.get());
    }

    @Test
    void wsHandshakeBlocksMissingTokenCrossUserIdorAndDisabledUsersWithExactStatus() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        TripTaskSessionMapper sessionMapper = mock(TripTaskSessionMapper.class);
        AuthHandshakeInterceptor interceptor = new AuthHandshakeInterceptor(userMapper, sessionMapper);

        TripTaskSession ownerTask = new TripTaskSession();
        ownerTask.setTaskId("task-owner");
        ownerTask.setUserId(10L);

        SysUser owner = new SysUser();
        owner.setId(10L);
        owner.setRole("USER");
        owner.setStatus(1);

        SysUser attacker = new SysUser();
        attacker.setId(20L);
        attacker.setRole("USER");
        attacker.setStatus(1);

        SysUser disabledOwner = new SysUser();
        disabledOwner.setId(10L);
        disabledOwner.setRole("USER");
        disabledOwner.setStatus(0);

        SysUser admin = new SysUser();
        admin.setId(1L);
        admin.setRole("ADMIN");
        admin.setStatus(1);

        ServletServerHttpRequest req = mock(ServletServerHttpRequest.class);
        HttpServletRequest servletReq = mock(HttpServletRequest.class);
        when(req.getServletRequest()).thenReturn(servletReq);
        when(req.getURI()).thenReturn(URI.create("ws://localhost:8080/ws/trip/task-owner?token=tok"));
        WebSocketHandler handler = mock(WebSocketHandler.class);

        // 缺 token -> 401
        when(servletReq.getParameter("token")).thenReturn(null);
        ServerHttpResponse r401 = mock(ServerHttpResponse.class);
        assertFalse(interceptor.beforeHandshake(req, r401, handler, new HashMap<>()));
        verify(r401).setStatusCode(HttpStatus.UNAUTHORIZED);

        when(servletReq.getParameter("token")).thenReturn("tok");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            // 任务不存在 -> 404
            stp.when(() -> StpUtil.getLoginIdByToken("tok")).thenReturn("10");
            when(userMapper.selectById(10L)).thenReturn(owner);
            when(sessionMapper.selectOne(any())).thenReturn(null);
            ServerHttpResponse r404 = mock(ServerHttpResponse.class);
            assertFalse(interceptor.beforeHandshake(req, r404, handler, new HashMap<>()));
            verify(r404).setStatusCode(HttpStatus.NOT_FOUND);

            when(sessionMapper.selectOne(any())).thenReturn(ownerTask);

            // 跨用户访问 -> 403
            stp.when(() -> StpUtil.getLoginIdByToken("tok")).thenReturn("20");
            when(userMapper.selectById(20L)).thenReturn(attacker);
            ServerHttpResponse r403Attacker = mock(ServerHttpResponse.class);
            assertFalse(interceptor.beforeHandshake(req, r403Attacker, handler, new HashMap<>()));
            verify(r403Attacker).setStatusCode(HttpStatus.FORBIDDEN);

            // 停用用户 -> 403
            stp.when(() -> StpUtil.getLoginIdByToken("tok")).thenReturn("10");
            when(userMapper.selectById(10L)).thenReturn(disabledOwner);
            ServerHttpResponse r403Disabled = mock(ServerHttpResponse.class);
            assertFalse(interceptor.beforeHandshake(req, r403Disabled, handler, new HashMap<>()));
            verify(r403Disabled).setStatusCode(HttpStatus.FORBIDDEN);

            // 任务所有者允许
            when(userMapper.selectById(10L)).thenReturn(owner);
            Map<String, Object> attrs = new HashMap<>();
            assertTrue(interceptor.beforeHandshake(req, mock(ServerHttpResponse.class), handler, attrs));
            assertEquals(10L, attrs.get("loginId"));

            // 管理员允许
            stp.when(() -> StpUtil.getLoginIdByToken("tok")).thenReturn("1");
            when(userMapper.selectById(1L)).thenReturn(admin);
            assertTrue(interceptor.beforeHandshake(req, mock(ServerHttpResponse.class), handler, new HashMap<>()));
        }
    }
}
