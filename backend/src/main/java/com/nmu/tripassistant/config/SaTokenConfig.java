package com.nmu.tripassistant.config;

import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.router.SaHttpMethod;
import cn.dev33.satoken.router.SaRouter;
import cn.dev33.satoken.stp.StpUtil;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class SaTokenConfig implements WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new SaInterceptor(handle -> {
            // 放行跨域预检请求，避免直连后端时 Authorization 头触发 401
            SaRouter.match(SaHttpMethod.OPTIONS).stop();
            SaRouter.match("/api/**")
                    .notMatch(
                            "/api/auth/login",
                            "/api/auth/register",
                            "/api/meta/**",
                            "/doc.html",
                            "/webjars/**",
                            "/swagger-resources/**",
                            "/swagger-ui/**",
                            "/v3/api-docs/**",
                            "/favicon.ico"
                    )
                    .check(r -> StpUtil.checkLogin());
            SaRouter.match("/api/admin/**").check(r -> StpUtil.checkRole("ADMIN"));
        })).addPathPatterns("/**");
    }
}
