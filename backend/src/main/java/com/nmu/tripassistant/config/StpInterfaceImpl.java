package com.nmu.tripassistant.config;

import cn.dev33.satoken.stp.StpInterface;
import com.nmu.tripassistant.user.entity.SysUser;
import com.nmu.tripassistant.user.mapper.SysUserMapper;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class StpInterfaceImpl implements StpInterface {

    private final SysUserMapper sysUserMapper;

    public StpInterfaceImpl(SysUserMapper sysUserMapper) {
        this.sysUserMapper = sysUserMapper;
    }

    @Override
    public List<String> getPermissionList(Object loginId, String loginType) {
        return List.of();
    }

    @Override
    public List<String> getRoleList(Object loginId, String loginType) {
        long id;
        try {
            id = Long.parseLong(String.valueOf(loginId));
        } catch (NumberFormatException e) {
            return List.of();
        }
        SysUser user = sysUserMapper.selectById(id);
        if (user == null || (user.getStatus() != null && user.getStatus() == 0)) {
            return List.of();
        }
        return user.getRole() == null || user.getRole().isBlank() ? List.of("USER") : List.of(user.getRole());
    }
}
