package com.nmu.tripassistant.user.controller;

import com.nmu.tripassistant.common.api.ApiResult;
import com.nmu.tripassistant.user.dto.AuthDtos;
import com.nmu.tripassistant.user.service.UserService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserService userService;

    public AuthController(UserService userService) {
        this.userService = userService;
    }

    @PostMapping("/register")
    public ApiResult<AuthDtos.LoginResponse> register(@Valid @RequestBody AuthDtos.RegisterRequest req) {
        return ApiResult.ok(userService.register(req));
    }

    @PostMapping("/login")
    public ApiResult<AuthDtos.LoginResponse> login(@Valid @RequestBody AuthDtos.LoginRequest req) {
        return ApiResult.ok(userService.login(req));
    }

    @PostMapping("/logout")
    public ApiResult<Void> logout() {
        userService.logout();
        return ApiResult.ok();
    }
}
