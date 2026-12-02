package com.millionlike.config;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.server.ResponseStatusException;

/**
 * 身份解析顺序：
 * 1. static 模式由 LikeAuthFilter 写入的 authUserId 请求属性；
 * 2. jwt 模式由 Spring Security 的 Jwt principal 提供 sub。
 */
public class CurrentUserIdArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(CurrentUserId.class)
                && String.class.equals(parameter.getParameterType());
    }

    @Override
    public Object resolveArgument(MethodParameter parameter,
                                  ModelAndViewContainer mavContainer,
                                  NativeWebRequest webRequest,
                                  WebDataBinderFactory binderFactory) {
        Object attribute = webRequest.getAttribute("authUserId", RequestAttributes.SCOPE_REQUEST);
        if (attribute instanceof String userId && !userId.isBlank()) {
            return userId;
        }

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()) {
            if (authentication.getPrincipal() instanceof Jwt jwt && jwt.getSubject() != null) {
                return jwt.getSubject();
            }
            if (!"anonymousUser".equals(authentication.getName())) {
                return authentication.getName();
            }
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "未认证");
    }
}
