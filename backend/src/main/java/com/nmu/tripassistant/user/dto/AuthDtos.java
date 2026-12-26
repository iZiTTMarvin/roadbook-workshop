package com.nmu.tripassistant.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public class AuthDtos {

    public record RegisterRequest(
            @NotBlank @Pattern(regexp = "^[A-Za-z0-9_\\-]{3,32}$", message = "用户名须为 3~32 位字母、数字、下划线或短横线") String username,
            @NotBlank @Size(min = 6, max = 64, message = "密码需 6~64 位") String password,
            @Size(max = 64, message = "昵称不超过 64 字") String nickname
    ) {
    }

    public record LoginRequest(
            @NotBlank String username,
            @NotBlank String password
    ) {
    }

    public record LoginResponse(String token, Long userId, String username, String nickname, String role) {
    }

    public record UserProfile(Long userId, String username, String nickname, String role, Object preference) {
    }
}
