package com.nmu.tripassistant.ws;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.nmu.tripassistant.trip.entity.TripTaskSession;
import com.nmu.tripassistant.trip.mapper.TripTaskSessionMapper;
import com.nmu.tripassistant.user.entity.SysUser;
import com.nmu.tripassistant.user.mapper.SysUserMapper;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriTemplate;

import java.net.URI;
import java.util.Map;

@Component
public class AuthHandshakeInterceptor implements HandshakeInterceptor {

    private static final UriTemplate TEMPLATE = new UriTemplate("/ws/trip/{taskId}");

    private final SysUserMapper userMapper;
    private final TripTaskSessionMapper sessionMapper;

    public AuthHandshakeInterceptor(SysUserMapper userMapper, TripTaskSessionMapper sessionMapper) {
        this.userMapper = userMapper;
        this.sessionMapper = sessionMapper;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        if (!(request instanceof ServletServerHttpRequest servlet)) {
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }
        String token = servlet.getServletRequest().getParameter("token");
        if (token == null || token.isBlank()) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        Object loginId = StpUtil.getLoginIdByToken(token);
        if (loginId == null) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        long userId;
        try {
            userId = Long.parseLong(String.valueOf(loginId));
        } catch (NumberFormatException e) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        SysUser user = userMapper.selectById(userId);
        if (user == null || (user.getStatus() != null && user.getStatus() == 0)) {
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }

        URI uri = request.getURI();
        Map<String, String> vars = TEMPLATE.match(uri.getPath());
        String taskId = vars.get("taskId");
        if (taskId == null || taskId.isBlank()) {
            response.setStatusCode(HttpStatus.BAD_REQUEST);
            return false;
        }
        TripTaskSession task = sessionMapper.selectOne(new LambdaQueryWrapper<TripTaskSession>()
                .eq(TripTaskSession::getTaskId, taskId));
        if (task == null) {
            response.setStatusCode(HttpStatus.NOT_FOUND);
            return false;
        }
        if (!user.getId().equals(task.getUserId()) && !"ADMIN".equals(user.getRole())) {
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }

        attributes.put("loginId", user.getId());
        attributes.put("taskId", taskId);
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
    }
}
