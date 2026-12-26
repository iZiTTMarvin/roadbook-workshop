package com.nmu.tripassistant.user.service;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.nmu.tripassistant.agent.dto.TravelPreference;
import com.nmu.tripassistant.common.exception.BizException;
import com.nmu.tripassistant.common.util.Jsons;
import com.nmu.tripassistant.user.dto.AuthDtos;
import com.nmu.tripassistant.user.entity.SysUser;
import com.nmu.tripassistant.user.mapper.SysUserMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
public class UserService {

    private final SysUserMapper mapper;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public UserService(SysUserMapper mapper) {
        this.mapper = mapper;
    }

    public AuthDtos.LoginResponse register(AuthDtos.RegisterRequest req) {
        Long exists = mapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, req.username().trim()));
        if (exists != null && exists > 0) {
            throw new BizException(400, "用户名已存在");
        }
        SysUser user = new SysUser();
        user.setUsername(req.username().trim());
        user.setPassword(encoder.encode(req.password()));
        user.setNickname(req.nickname() == null || req.nickname().isBlank() ? req.username().trim() : req.nickname().trim());
        user.setRole("USER");
        user.setStatus(1);
        user.setPreferenceJson(Jsons.toJson(TravelPreference.defaults()));
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(LocalDateTime.now());
        mapper.insert(user);
        StpUtil.login(user.getId());
        return toLogin(user);
    }

    public AuthDtos.LoginResponse login(AuthDtos.LoginRequest req) {
        SysUser user = mapper.selectOne(new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, req.username().trim()));
        if (user == null || !encoder.matches(req.password(), user.getPassword())) {
            throw new BizException(400, "账号或密码错误");
        }
        if (user.getStatus() != null && user.getStatus() == 0) {
            throw new BizException(403, "账号已停用");
        }
        StpUtil.login(user.getId());
        return toLogin(user);
    }

    public void logout() {
        StpUtil.logout();
    }

    public SysUser requireCurrent() {
        long id = StpUtil.getLoginIdAsLong();
        SysUser user = mapper.selectById(id);
        if (user == null) {
            StpUtil.logout();
            throw new BizException(401, "用户不存在");
        }
        if (user.getStatus() != null && user.getStatus() == 0) {
            StpUtil.logout();
            throw new BizException(403, "账号已停用");
        }
        return user;
    }

    public AuthDtos.UserProfile profile() {
        SysUser user = requireCurrent();
        return new AuthDtos.UserProfile(user.getId(), user.getUsername(), user.getNickname(), user.getRole(),
                Jsons.fromJson(user.getPreferenceJson(), TravelPreference.class));
    }

    public TravelPreference updatePreference(TravelPreference preference) {
        SysUser user = requireCurrent();
        TravelPreference clean = preference == null ? TravelPreference.defaults() : preference;
        mapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, user.getId())
                .set(SysUser::getPreferenceJson, Jsons.toJson(clean))
                .set(SysUser::getUpdatedAt, LocalDateTime.now()));
        return clean;
    }

    public BCryptPasswordEncoder encoder() {
        return encoder;
    }

    private AuthDtos.LoginResponse toLogin(SysUser user) {
        return new AuthDtos.LoginResponse(StpUtil.getTokenValue(), user.getId(), user.getUsername(),
                user.getNickname(), user.getRole());
    }
}
