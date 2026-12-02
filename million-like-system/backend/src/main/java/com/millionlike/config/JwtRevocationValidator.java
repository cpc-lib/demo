package com.millionlike.config;

import com.millionlike.service.SessionRevocationService;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * JWT 吊销校验：sub 对应 userId 的令牌签发时间早于吊销时间则判定失效。
 */
public class JwtRevocationValidator implements OAuth2TokenValidator<Jwt> {

    private final SessionRevocationService revocationService;

    public JwtRevocationValidator(SessionRevocationService revocationService) {
        this.revocationService = revocationService;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
        String subject = token.getSubject();
        if (subject == null) {
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "缺少 sub claim", null));
        }
        if (revocationService.isRevoked(subject, token.getIssuedAt())) {
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "令牌已被吊销", null));
        }
        return OAuth2TokenValidatorResult.success();
    }
}
