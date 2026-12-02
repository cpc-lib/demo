# PulseLike · 百万级高并发点赞系统（Spring Boot 3 + React 19）

## 核心架构特性
- **L1 Caffeine 本地热点缓存**：1.5s 短 TTL 拦截热点内容的高频计数读流量。
- **L2 分片 + Lua 原子脚本**：64 分片消除 BigKey，计数拆为「存量基线 + 16 桶增量」消除单键 HotKey；同目标全部 Key 共享 `{bizType:targetId}` hash tag，兼容 Redis Cluster 单 slot 原子执行，并在脚本内单 RTT 聚合返回精确总数。
- **Write-Behind 写合并削峰**：内存聚合缓冲折叠同一用户在刷盘窗口内的重复切换，事务成功后再出队，后台批量 Upsert 入库，失败自动重试。
- **定时对账修复**：每轮只对账最近活跃的 N 个目标，以 DB 点赞明细为准，发现引擎计数偏低时自动重建用户分片集合与计数，兜底缓存丢数据。
- **Bearer Token 鉴权**：所有 API 校验令牌并以令牌身份判定 userId，请求体不再信任 userId；压测接口在 prod 环境默认关闭。
- **用户级令牌桶防刷限流**：拦截恶意刷赞流量，返回 `429 Too Many Requests`。
- **React 乐观更新 + 防抖意图合并**：点击 0ms 响应，连续狂点折叠为最终状态，异常自动回滚。

## 点赞核心流程图

```mermaid
flowchart TD
    A["用户点击点赞 / 取消点赞"] --> B["React 乐观更新 UI (0ms 响应)"]
    B --> C["240ms 防抖意图合并 (useOptimisticLike)"]
    C --> D{"最终状态 == 服务端已确认状态?"}
    D -- "是 (连续点击抵消)" --> E["零网络请求直接结束"]
    D -- "否" --> F["POST /api/v1/likes/toggle"]

    F --> G{"用户级令牌桶限流 (RateLimiterService)"}
    G -- "超限拦截" --> H["返回 429 Too Many Requests"]
    H --> I["前端自动回滚至服务端确认态并提示"]

    G -- "放行" --> J["L2 存储引擎原子切换 (64 分片)"]
    J --> K["Local 分片内存引擎 / Redis Lua 原子脚本\n查重 + 写关系 Set + 增减计数"]
    K --> L["同步更新 L1 Caffeine 本地热点缓存 (TTL 1.5s)"]
    L --> M{"状态是否实际变更 (changed)?"}

    M -- "否 (幂等重复请求)" --> N["返回 LikeActionResponse"]
    M -- "是" --> O["写入 Write-Behind 内存聚合缓冲\n折叠同用户重复操作并标记 dirtyTargets"]
    O --> N
    N --> P["前端校准点赞状态与最新计数"]

    O -. "定时 2s / 手动刷盘 (TransactionTemplate)" .-> Q["WriteBehindFlushService 批量刷盘\n每批最多 500 条 + 读取 L2 权威计数"]
    Q -. "批量 Upsert" .-> R[("MySQL 8 / H2 数据库\nlike_record + like_count")]
```

## 快速启动

### 1. 零依赖本地模式（默认：分片并发内存引擎 + H2）
```powershell
# 启动后端 (端口 8080)
cd backend
mvn spring-boot:run

# 新终端启动前端 (端口 5173)
cd frontend
npm install
npm run dev
```
浏览器打开 `http://localhost:5173` 即可体验点赞、切号验证幂等、以及点击右上角「高并发压测」实时观察 QPS 与写合并削峰比。

> 演示身份与令牌：`user_1001 / demo-token-1001`、`user_1002 / demo-token-1002`、`user_1003 / demo-token-1003`、`user_9999 / demo-token-9999`（可通过环境变量 `LIKE_TOKEN_*` 覆盖）。压测接口由 `like.stress-test.enabled` 控制，prod profile 默认关闭。
>
> 鉴权模式由 `like.auth.mode` 控制：`static`（默认，本地演示）使用上述静态令牌；`jwt`（prod）校验外部 IdP 签发的 JWT，需要配置 `JWT_ISSUER_URI` 或 `JWT_JWK_SET_URI`，并按 `roles` 授予 `OPS` / `ADMIN`。管理员可调用 `POST /api/v1/admin/users/{userId}/revoke` 踢出用户（Redis 吊销）。

### 2. 生产级中间件模式（Redis 7 Lua + MySQL 8）
```powershell
docker compose up -d
cd backend
mvn spring-boot:run -Dspring-boot.run.profiles=prod
```
