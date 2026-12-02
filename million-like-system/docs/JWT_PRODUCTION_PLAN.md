# 生产环境 JWT 接入改造方案

> 目标：把当前 `LikeAuthFilter` 的静态 Token 演示鉴权，替换为生产可用的 JWT 鉴权体系；令牌由统一身份提供方（IdP / 网关 / 企业 SSO）签发，本服务只负责校验与授权，不承担登录职责。

---

## 1. 现状与差距

当前实现：

- `LikeAuthFilter` 校验 `Authorization: Bearer <token>`，通过 `like.auth.tokens` 的 userId → token 静态映射反查身份。
- 前端 `likeApi.ts` 内置 4 个演示令牌。
- 压测接口通过 `like.stress-test.enabled` 全局开关控制。
- 业务接口已不信任请求体中的 userId，方向正确。

生产不可用的原因：

| 问题 | 影响 |
| --- | --- |
| 静态令牌写在前端 bundle 与配置里 | 任何人可冒充任意演示用户 |
| 无过期时间、无签名、无签发方 | 令牌泄露后永久有效 |
| 无密钥轮换、无吊销 | 无法满足安全审计与踢人要求 |
| 无角色/权限模型 | 无法区分普通用户与运维压测权限 |
| 无标准错误语义 | 客户端难以统一处理 401 / 刷新 / 重新登录 |

---

## 2. 目标架构

推荐采用 **OIDC/OAuth2 + Spring Security Resource Server**，令牌使用 **RS256 非对称签名**。

```text
┌─────────┐   1. 登录/授权码+PKCE    ┌──────────────┐
│ 浏览器  │ ───────────────────────▶ │ IdP / SSO    │
│ (React) │ ◀─────────────────────── │ Keycloak 等  │
└────┬────┘   2. access_token(JWT)   └──────┬───────┘
     │                                       │ 发布 JWKS
     │ 3. Authorization: Bearer <JWT>        │
     ▼                                       ▼
┌────────────────────────────────────────────────────┐
│ million-like-backend                               │
│ Spring Security Resource Server                    │
│  - 验签（JWKS，支持 kid 轮换）                     │
│  - 校验 iss / aud / exp / nbf                      │
│  - sub -> userId，roles -> ROLE_*                  │
│  - 可选：Redis 吊销检查                            │
└────────────────────────────────────────────────────┘
```

关键原则：

1. **本服务不签发令牌**。登录、密码、验证码、MFA 全部由 IdP/SSO 负责，避免在业务服务里重复建设账号体系。
2. **只用 `sub` 作为 userId**，不要用用户名、手机号等可变或敏感字段。
3. **RS256 + JWKS**，不要用 HS256 共享密钥；多服务场景下共享密钥无法安全轮换。
4. **短期 access token（建议 15 分钟）+ refresh token（建议 7 天，轮换）**。
5. 前端 access token 只放内存；refresh token 放 `HttpOnly + Secure + SameSite` Cookie，或采用 BFF 模式。

---

## 3. 令牌规范

### 3.1 Claims

```json
{
  "iss": "https://sso.example.com/realms/million-like",
  "aud": "million-like",
  "sub": "user_1001",
  "iat": 1760000000,
  "exp": 1760000900,
  "nbf": 1760000000,
  "jti": "0f4b1c2e-...",
  "roles": ["USER"],
  "scope": "like:read like:write"
}
```

| Claim | 用途 | 约束 |
| --- | --- | --- |
| `sub` | 业务 userId | 稳定、不可变、非 PII |
| `aud` | 受众 | 固定为 `million-like`，服务端强校验 |
| `iss` | 签发方 | 与 JWKS 配置一致，强校验 |
| `exp` / `nbf` | 有效期 | 允许 60 秒时钟偏移 |
| `jti` | 令牌唯一 ID | 用于审计与精确吊销（可选） |
| `roles` | 角色 | `USER`、`OPS`、`ADMIN` |
| `scope` | 细粒度权限 | 可选，接口级授权使用 |

### 3.2 角色与接口映射

| 接口 | 所需权限 |
| --- | --- |
| `GET /api/v1/feed` | 已认证 |
| `POST /api/v1/likes/toggle` | 已认证 |
| `GET /api/v1/system-status` | 已认证（或 `OPS`） |
| `POST /api/v1/system-status/flush` | `OPS` |
| `POST /api/v1/stress-test` | `OPS` + `like.stress-test.enabled=true` |
| `POST /api/v1/admin/users/{id}/revoke` | `ADMIN` |

建议把「查看遥测」也收敛到 `OPS`，避免普通用户看到内部指标。

---

## 4. 后端改造清单

### 4.1 依赖

`backend/pom.xml` 新增：

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-oauth2-resource-server</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.security</groupId>
    <artifactId>spring-security-test</artifactId>
    <scope>test</scope>
</dependency>
```

Spring Boot 3.4.x 会自动引入 Spring Security 6.4 与 Nimbus JOSE。

### 4.2 安全配置

新增 `config/SecurityConfig.java`：

```java
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
                                            JwtAuthenticationConverter jwtConverter,
                                            AuthenticationEntryPoint entryPoint,
                                            AccessDeniedHandler deniedHandler) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(Customizer.withDefaults())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/actuator/health", "/actuator/info").permitAll()
                .requestMatchers("/error").permitAll()
                .anyRequest().authenticated()
            )
            .oauth2ResourceServer(oauth2 -> oauth2
                .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtConverter))
                .authenticationEntryPoint(entryPoint)
                .accessDeniedHandler(deniedHandler)
            );
        return http.build();
    }

    @Bean
    JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("roles");
        authorities.setAuthorityPrefix("ROLE_");

        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setPrincipalClaimName(JwtClaimNames.SUB);
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }
}
```

### 4.3 JWT 解码与校验

在 `application.yml` 配置：

```yaml
spring:
  security:
    oauth2:
      resourceserver:
        jwt:
          issuer-uri: ${JWT_ISSUER_URI}
          jwk-set-uri: ${JWT_JWK_SET_URI:}
          audiences: million-like
```

如果 IdP 的 issuer 可发现（`/.well-known/openid-configuration`），只需 `issuer-uri`；否则显式配置 `jwk-set-uri`。

自定义解码器以收紧时钟偏移与校验项：

```java
@Bean
JwtDecoder jwtDecoder(OAuth2ResourceServerProperties properties) {
    String issuer = properties.getJwt().getIssuerUri();
    NimbusJwtDecoder decoder = issuer != null
            ? JwtDecoders.fromIssuerLocation(issuer)
            : NimbusJwtDecoder.withJwkSetUri(properties.getJwt().getJwkSetUri()).build();

    OAuth2TokenValidator<Jwt> withIssuer = JwtValidators.createDefaultWithIssuer(issuer);
    OAuth2TokenValidator<Jwt> audience = new JwtClaimValidator<List<String>>(
            JwtClaimNames.AUD,
            aud -> aud != null && aud.contains("million-like")
    );
    OAuth2TokenValidator<Jwt> issuerAndAudience =
            new DelegatingOAuth2TokenValidator<>(withIssuer, audience);

    decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
            issuerAndAudience,
            new JwtTimestampValidator(Duration.ofSeconds(60))
    ));
    return decoder;
}
```

注意：`JwtValidators.createDefaultWithIssuer` 已包含时间校验；上面的组合用于显式控制 60 秒偏移。

### 4.4 控制器改造

`LikeController` 用 `@AuthenticationPrincipal Jwt` 替换 `@RequestAttribute("authUserId")`：

```java
@GetMapping("/feed")
public List<FeedItemDto> getFeed(@AuthenticationPrincipal Jwt jwt) {
    return likeService.getFeedWithLikeStatus(jwt.getSubject());
}

@PostMapping("/likes/toggle")
public LikeActionResponse toggleLike(@AuthenticationPrincipal Jwt jwt,
                                     @Valid @RequestBody LikeActionRequest request) {
    return likeService.toggleLike(jwt.getSubject(), request, false);
}

@PreAuthorize("hasRole('OPS')")
@PostMapping("/stress-test")
public StressTestResult runStressTest(@Valid @RequestBody StressTestRequest request) {
    return likeService.runStressTest(request);
}

@PreAuthorize("hasRole('OPS')")
@PostMapping({"/system-status/flush", "/metrics/flush"})
public WriteBehindFlushService.FlushLogEntry manualFlush() {
    return likeService.triggerManualFlush();
}
```

`LikeActionRequest` 已经移除了 `userId`，接口契约不需要再变。

### 4.5 删除演示鉴权

- 删除 `config/LikeAuthFilter.java`。
- 删除 `config/LikeAuthProperties.java`。
- 删除 `application.yml` 中的 `like.auth.tokens`。
- 前端删除 `DEMO_TOKENS`。

如果本地开发仍需要快速联调，建议使用本地 Keycloak 容器或 dev profile 的 HS256 解码器，**不要把静态 Token 带回生产配置**。

### 4.6 统一 401 / 403 响应

实现 `AuthenticationEntryPoint` 与 `AccessDeniedHandler`，返回与现有 `GlobalExceptionHandler` 一致的 JSON：

```json
{ "status": 401, "message": "未认证或令牌无效", "timestamp": "..." }
```

401 场景：缺失令牌、签名错误、过期、iss/aud 不匹配。
403 场景：角色不足（如 USER 调压测）、压测开关关闭。

### 4.7 测试

用 `spring-security-test` 构造 JWT，覆盖：

- 无令牌 → 401
- 过期令牌 → 401
- 错误签名 / 错误 iss / 错误 aud → 401
- `USER` 调 `/feed` → 200
- `USER` 调 `/stress-test` → 403
- `OPS` 调 `/stress-test`（开关开启）→ 200
- 开关关闭时即使是 `OPS` → 403
- `sub` 正确映射为响应中的 `userId`

---

## 5. 前端改造清单

### 5.1 登录方式

推荐 OIDC 授权码 + PKCE：

```text
打开页面 → 检查内存中的 access_token
  ├─ 有效：正常请求
  └─ 无效：跳转 IdP 登录页 → 回调携带 code → 换 token → 回到原页面
```

如果公司已有统一登录网关，也可以由网关完成登录并向下游注入用户身份，前端只需携带网关注入的 Cookie/Token。

### 5.2 Token 存储

| Token | 存储位置 | 说明 |
| --- | --- | --- |
| access_token | 内存（React state / auth context） | 刷新页面后重新获取 |
| refresh_token | `HttpOnly; Secure; SameSite=Lax` Cookie | 前端 JS 不可读 |
| id_token | 不需要持久化 | 仅用于登录态展示 |

不要使用 `localStorage` 存 access token，降低 XSS 窃取风险。

### 5.3 API 客户端

`likeApi.ts` 改为从 auth context 取 token：

```ts
async function requestJson<T>(url: string, token: string | null, init?: RequestInit) {
  const res = await fetch(url, {
    ...init,
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...init?.headers,
    },
  });
  if (res.status === 401) {
    // 触发一次静默刷新，失败则跳转登录
    throw new UnauthorizedError();
  }
  // ...
}
```

同时：

- 删除顶部的「切换身份」下拉框，身份由登录态决定。
- 压测入口仅对 `OPS` 角色展示；后端仍然必须校验，前端隐藏只是体验优化。
- 401 统一跳转登录，403 显示无权限提示。

### 5.4 CORS

当前 `CorsConfig` 只允许 `localhost`。生产需要：

- 通过配置项注入允许的精确域名，禁止通配。
- 若 refresh token 走 Cookie 且跨域，需要 `allowCredentials(true)` + 精确 Origin。
- 更推荐前后端同域部署（Nginx 反代 `/api`），避免 CORS 与 Cookie 复杂性。

---

## 6. 登出、踢人与吊销

JWT 天然无状态，默认只能等 `exp` 过期。为满足「后端可控踢人」，增加一层轻量吊销检查：

### 6.1 方案：按用户记录吊销时间

Redis：

```text
key   = auth:revoked-before:{userId}
value = 吊销生效的 epoch 秒
TTL   = access token 最大有效期（如 20 分钟）
```

校验器逻辑：

```java
if (jwt.getIssuedAt().toEpochMilli() / 1000 <= revokedBefore(userId)) {
    throw new InvalidBearerTokenException("token revoked");
}
```

优点：不按 `jti` 存海量 key，内存占用低；一次吊销即可让该用户所有旧令牌失效。

性能：每请求一次 Redis GET。可加 5 秒本地 Caffeine 缓存，并通过 Pub/Sub 广播失效，将额外开销降到可接受范围。

### 6.2 管理接口

```java
@PreAuthorize("hasRole('ADMIN')")
@PostMapping("/admin/users/{userId}/revoke")
public void revoke(@PathVariable String userId) {
    sessionRevocationService.revokeAllBefore(userId, Instant.now());
}
```

踢人能力完全由后端控制，前端无任何决定权，符合现有安全要求。

### 6.3 Refresh Token

refresh token 的吊销、轮换与复用检测应由 IdP 负责；业务服务不保存 refresh token。

---

## 7. 压测接口最终收口

双保险：

1. `@PreAuthorize("hasRole('OPS')")`：只有运维角色可调用。
2. `like.stress-test.enabled`：prod 默认 `false`，即使拿到 OPS 令牌也无法执行。

建议生产直接返回 `404 Not Found` 隐藏接口存在，而不是 403；是否采用取决于团队对可观测性的偏好。

同时在网关层限制该路径的来源 IP 或内网访问，形成第三道防线。

---

## 8. 迁移与灰度步骤

### 阶段 0：身份体系准备

1. 在 IdP 注册客户端 `million-like-web`，回调地址指向生产域名。
2. 定义角色 `USER` / `OPS` / `ADMIN`，为演示账号与运维账号授权。
3. 确认 token 有效期：access 15 分钟、refresh 7 天、允许 60 秒时钟偏移。
4. 确认 JWKS 地址与 issuer。

### 阶段 1：后端接入 JWT（不删旧鉴权）

1. 引入依赖、新增 `SecurityConfig`、配置 issuer/JWKS。
2. Controller 改用 `@AuthenticationPrincipal Jwt`。
3. 用真实令牌完成接口验证（feed、toggle、metrics、stress、flush）。
4. 旧 `LikeAuthFilter` 暂时保留但通过 profile 关闭，保证可回滚。

### 阶段 2：前端切换登录

1. 接入 OIDC PKCE，删除静态令牌与身份切换。
2. 处理 401 刷新、403 提示、退出登录。
3. 仅对 `OPS` 展示压测入口。

### 阶段 3：切流与清理

1. 网关按比例切流或蓝绿发布，观察 401/403 比例与 JWT 校验耗时。
2. 全量后删除 `LikeAuthFilter`、`LikeAuthProperties`、`like.auth.tokens` 与前端 `DEMO_TOKENS`。
3. 开启令牌吊销检查与管理接口。

### 回滚策略

- 保留上一个版本镜像，回滚时恢复旧过滤器与静态令牌配置。
- JWT 与静态令牌不要在同一请求链上同时启用，避免身份覆盖歧义。
- 数据层无变更，回滚不涉及数据迁移。

---

## 9. 验证清单

| 场景 | 预期 |
| --- | --- |
| 无 Authorization | 401 |
| 随机字符串令牌 | 401 |
| 签名错误 | 401 |
| 已过期 | 401 |
| `iss` 不匹配 | 401 |
| `aud` 不匹配 | 401 |
| 有效 USER 调 feed | 200 |
| 有效 USER 调压测 | 403 |
| 有效 OPS 调压测（开关开） | 200 |
| 有效 OPS 调压测（开关关） | 403 / 404 |
| 被吊销用户旧令牌 | 401 |
| JWKS 轮换（旧 kid 仍在缓存期） | 正常通过，缓存刷新后旧 kid 失效 |
| 时钟偏移 30 秒 | 正常通过 |
| 时钟偏移 5 分钟 | 401 |

---

## 10. 风险与取舍

| 决策 | 取舍 |
| --- | --- |
| 外部 IdP 校验，不自建登录 | 需要公司已有 SSO；但避免重复建设账号体系 |
| RS256 + JWKS | 配置比 HS256 复杂；但支持安全轮换与多服务 |
| 短期 access token | 用户需要更频繁刷新；换取泄露后的暴露窗口更短 |
| Redis 吊销检查 | 每请求多一次 GET；换取后端可控踢人 |
| 前端隐藏压测入口 | 仅体验优化，安全仍以后端鉴权为准 |
| 不自建 refresh token | 依赖 IdP 能力；但职责边界清晰 |

---

## 11. 本次改造涉及的文件

后端：

- `backend/pom.xml`
- `backend/src/main/java/com/millionlike/config/SecurityConfig.java`（新增）
- `backend/src/main/java/com/millionlike/config/LikeAuthFilter.java`（删除）
- `backend/src/main/java/com/millionlike/config/LikeAuthProperties.java`（删除）
- `backend/src/main/java/com/millionlike/controller/LikeController.java`
- `backend/src/main/java/com/millionlike/controller/GlobalExceptionHandler.java`（补充 401/403 响应）
- `backend/src/main/resources/application.yml`
- `backend/src/test/java/com/millionlike/*`（补充安全测试）

前端：

- `frontend/src/api/likeApi.ts`
- `frontend/src/App.tsx`
- `frontend/src/components/HeaderBar.tsx`（移除身份切换）
- `frontend/src/components/StressTestModal.tsx`（按角色展示）
- 新增 `frontend/src/auth/*`（登录态、刷新、路由守卫）

---

## 12. 结论

推荐路径：**IdP 签发 RS256 JWT + Spring Security Resource Server 校验 + Redis 吊销时间踢人 + 前端 OIDC PKCE**。

该方案不改变现有点赞业务接口契约，鉴权从「静态白名单」升级为标准 OAuth2 资源服务器模式，同时保留后端对踢人和压测权限的绝对控制。

---

## 13. 落地状态（已实现）

按评审确认的折中方案完成：

- 后端支持双模式：`like.auth.mode=static`（默认，本地演示静态令牌）与 `like.auth.mode=jwt`（生产资源服务器）。
- JWT 模式实现 issuer/JWKS 校验、audience 校验、`roles -> ROLE_*` 映射、60 秒时钟偏移；压测与手动刷盘使用 `@PreAuthorize("hasRole('OPS')")`。
- 实现 Redis 吊销：`auth:revoked-before:{userId}` + 5 秒本地缓存；`POST /api/v1/admin/users/{userId}/revoke` 需要 `ADMIN`。
- Controller 通过 `@CurrentUserId` 统一解析 static 属性与 JWT subject。
- 401/403 统一 JSON；JWKS 不可达时返回 503，避免暴露 500 堆栈。
- 前端抽取 `auth/token.ts` 作为 TokenProvider，默认使用 dev 静态令牌，并预留 `setOidcAccessToken` 供 OIDC 回调写入。

已验证：后端测试、前端构建、static 模式完整接口、jwt 模式 401/503、CORS 预检、吊销写 Redis。

仍待接入真实环境：

- 配置真实 IdP 的 `JWT_ISSUER_URI` / `JWT_JWK_SET_URI`，并验证真实签名的 401/403 与 `kid` 轮换。
- 前端 OIDC 授权码 + PKCE 登录与刷新流程（当前仅预留 TokenProvider 接口）。
- 生产 CORS 白名单改为精确域名（当前保留 localhost 通配）。
- 基于真实 JWT 的自动化安全测试（当前已有接口级验证，未覆盖过期/错 aud 等全部矩阵）。
