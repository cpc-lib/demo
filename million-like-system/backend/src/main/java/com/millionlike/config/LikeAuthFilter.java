package com.millionlike.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 本地演示用静态 Bearer Token 过滤器，仅在 like.auth.mode=static 时生效。
 * 生产 jwt 模式由 Spring Security Resource Server 接管。
 */
@Component
@ConditionalOnProperty(name = "like.auth.mode", havingValue = "static", matchIfMissing = true)
public class LikeAuthFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final LikeAuthProperties authProperties;

    public LikeAuthFilter(LikeAuthProperties authProperties) {
        this.authProperties = authProperties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();
        if ("OPTIONS".equalsIgnoreCase(request.getMethod()) || !path.startsWith("/api/")) {
            filterChain.doFilter(request, response);
            return;
        }

        String header = request.getHeader("Authorization");
        String token = header != null && header.startsWith(BEARER_PREFIX)
                ? header.substring(BEARER_PREFIX.length()).trim()
                : null;
        String userId = (token == null || token.isEmpty()) ? null : authProperties.resolveUserId(token);
        if (userId == null) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "未认证或令牌无效");
            return;
        }
        request.setAttribute("authUserId", userId);
        filterChain.doFilter(request, response);
    }

    private void writeError(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"status\":" + status + ",\"message\":\"" + message + "\"}");
    }
}
