package com.millionlike.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 身份服务异常兜底：
 * JWKS 不可达等基础设施故障会被 Spring Security 包装为 AuthenticationServiceException，
 * 且默认不会被 401 EntryPoint 处理，这里统一转成 503，避免向客户端暴露 500 堆栈。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AuthServiceFailureFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            filterChain.doFilter(request, response);
        } catch (AuthenticationServiceException ex) {
            if (response.isCommitted()) {
                throw ex;
            }
            response.resetBuffer();
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"status\":503,\"message\":\"身份服务暂不可用，请稍后重试\"}");
        }
    }
}
