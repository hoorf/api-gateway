# api-gateway

一个基于 Spring / Servlet 的 HTTP API 网关，即插即用。包含以下模块：

- `design`：网关核心模型、SPI 接口与异常定义
- `api-gateway-core`：网关核心实现（认证、限流、配额、并发控制、调用器、监控等）
- `api-gateway-test`：Spring Boot 示例与集成测试

## 功能特性

- 统一响应结构：`{"code":"200","message":"ok","data":...,"requestId":"..."}`，HTTP 状态码与错误码一致（200/400/401/403/404/405/413/415/429/500/503）
- API 扫描与注册：`@MappingApi` 自动发现，启动时检测重复 API 名称，配置热刷新（原子替换快照）
- 调用前处理链（按 order）：黑名单 -> 签名认证 -> 访问限流/配额 -> 并发控制 -> 参数校验
- 调用后处理链：并发许可释放、指标采集
- 本地直接调用 Spring Bean，或通过 HTTP 远程调用（轮询、重试、熔断）
- 访问控制：令牌桶 QPS 限流、日/月配额、并发控制、IP/App 黑白名单、白名单跳过限流
- 请求接入：支持 query/form 的 `method` + `params` 传参，以及 `application/json` 请求体（上限 `gateway.http.max-body-bytes`，默认 1 MiB）
- 签名认证：AppId + HMAC-SHA256，支持时间戳过期校验、Nonce 防重放、密钥 AES-GCM 加密配置、吊销/有效期/接口授权
- 运行模式：
  - `standalone`（默认）：完全本地内存实现，**不依赖 Redis**
  - `distributed`：使用 Redis 实现 Nonce、限流、配额、并发租约（Lua 原子脚本 + 心跳续租）
- 监控管理：内置自包含静态监控页面（无 CDN 依赖）与 JSON API
- 运行期凭证治理：通过 Admin API 在线创建、查看（脱敏）、更新、轮换、吊销应用凭证，支持加密状态文件持久化、缓存即时失效与操作审计
- SPI 可插拔装配：`Invoker`、`Authentication`、`CredentialStore`、`MetricsCollector`、`NonceStore`、`RateLimiter`、`QuotaCounter`、`ConcurrencyLimiter` 支持 Spring Bean 或 `GatewayComponents` 注入，缺省按 `gateway.mode` 使用本地/Redis 实现

## 快速开始

### 1. 依赖与自动装配

引入 `api-gateway-core` 后，Spring Boot 会自动注册：

- `GatewayEngine`
- `ApiServlet`，默认映射 `/api`
- 当 `gateway.admin.enabled=true` 时注册管理 Servlet `/gateway-admin/*`

均可在 `application.properties` 中调整。

### 2. 示例应用

启动 `api-gateway-test` 中的 `ApiGatewayTestApplication` 后访问：

- 网关调用：`http://localhost:8080/api?method=org.hrf.user&params={"id":"42"}`
- 监控页面：`http://localhost:8080/gateway-admin/`（请求头 `X-Admin-Token: demo-admin-token` 或 `?token=demo-admin-token`）
- 监控接口：
  - `GET /gateway-admin/api/overview`
  - `GET /gateway-admin/api/metrics?windowSeconds=60`
  - `GET /gateway-admin/api/logs?limit=100`
  - `POST /gateway-admin/api/reload`
  - `GET/POST /gateway-admin/api/credentials`、`GET/PUT/DELETE /gateway-admin/api/credentials/{appId}`、`POST /gateway-admin/api/credentials/{appId}/rotate`（凭证管理，详见下文）

### 3. 调用方式

所有请求通过 Servlet 的 `method`（API 名称）与 `params`（JSON 对象字符串）传参，支持 `GET/POST` 等 HTTP 方法。例如：

```bash
curl 'http://localhost:8080/api?method=org.hrf.add&params=%7B%22a%22%3A3%2C%22b%22%3A4%7D'
```

也支持标准 JSON 请求体（`Content-Type: application/json` 或 `application/*+json`，仅支持 UTF-8）：

```bash
curl -X POST 'http://localhost:8080/api' \
  -H 'Content-Type: application/json; charset=UTF-8' \
  -d '{"method":"org.hrf.add","params":{"a":3,"b":4}}'
```

- JSON 模式下请求体是唯一权威来源，query 中的 `method`/`params` 会被忽略；`params` 可省略或为 `null`（等价空对象），否则必须是 JSON 对象。
- 未设置 `Content-Type`、`application/x-www-form-urlencoded`、`multipart/form-data` 继续走原有 query/form 逻辑（legacy 模式）。

## SPI 自定义装配

默认组件按 `gateway.mode` 创建；也可以通过 Spring Bean 或代码注入自定义实现：

- 支持的 SPI：`Invoker`、`Authentication`、`CredentialStore`、`MetricsCollector`、`NonceStore`、`RateLimiter`、`QuotaCounter`、`ConcurrencyLimiter`。
- Spring Boot：声明对应类型的 `@Bean`（每种类型最多一个，或有 `@Primary`），会自动收集到 `GatewayComponents`；也可以直接声明 `GatewayComponents` Bean 完全接管。
- 非 Boot：调用 `GatewayEngine.create(context, environment, properties, GatewayComponents.builder()...build())`，原 3 参 `create` 继续可用。
- 所有权：注入的组件由调用方/Spring 容器负责关闭，engine 不会调用其 `close()/stop()`；engine 只关闭自己创建的 `RedisClient`、`RedisConcurrencyLimiter`、默认 `MetricsCollector` 以及内部线程池。`GatewayEngine.close()` 幂等。
- `standalone` 模式不会创建 `RedisClient` 或任何 Redis 组件；`distributed` 仅在缺省组件需要或开启定时配置轮询时才创建，切换模式需重启。
- 注入自定义 `CredentialStore` 时直接用于认证与管理视图（`source=EXTERNAL`），engine 不加载/覆盖 `gateway.auth.state-file`，也不额外包裹缓存；实现 `isWritable()=true` 并覆盖 `put/revoke/list` 后可通过 Admin API 管理，只读 store 上执行写操作返回 501。

## 配置说明

### 基础配置

```properties
gateway.enabled=true
gateway.mode=standalone          # standalone | distributed
gateway.servlet-mapping=/api
gateway.admin-servlet-mapping=/gateway-admin/*

gateway.defaults.timeout=3000ms
gateway.defaults.wait-timeout=0ms
gateway.defaults.qps=100
gateway.defaults.burst=200
gateway.defaults.daily-quota=100000
gateway.defaults.monthly-quota=3000000
gateway.defaults.max-concurrency=50
gateway.defaults.concurrency-key=api
gateway.http.max-body-bytes=1048576   # JSON 请求体上限（字节），必须为正整数
```

`gateway.http.max-body-bytes` 默认 `1048576`（1 MiB）；小于等于 0 会在配置加载/刷新时抛 `IllegalArgumentException` 并保留旧配置。legacy form 请求体仍由 Servlet 容器限制。

时间格式支持 `ms`、`s`、`m`、`h`、`d` 后缀；纯数字时按该配置的默认单位解析：超时、配置刷新间隔、Redis timeout 默认毫秒，`clock-skew`、`nonce-ttl`、`lease-ttl`、`heartbeat-interval` 默认秒。

### 监控管理

```properties
gateway.admin.enabled=true
gateway.admin.token=change-me
gateway.admin.ip-allowlist=127.0.0.1,10.0.0.0/8
```

- 监控 API 需要 `X-Admin-Token` 请求头或 `token` 查询参数（同时支持 IP/CIDR 白名单）
- 静态监控页面 `/gateway-admin/` 可不带 token 打开（页面内输入 token 后查询 API）

### 全局黑白名单

```properties
gateway.blacklist.ips=10.1.2.3
gateway.blacklist.apps=bad-app
gateway.whitelist.ips=127.0.0.1
gateway.whitelist.apps=vip-app
```

### 动态 API / App 规则

配置直接读取 Spring `Environment`，因此支持带点的 API 名称（如 `org.hrf.user`）：

```properties
# API 级规则
gateway.apis.org.hrf.user.auth=required            # required | optional | none
gateway.apis.org.hrf.user.qps=10
gateway.apis.org.hrf.user.burst=20
gateway.apis.org.hrf.user.daily-quota=10000
gateway.apis.org.hrf.user.monthly-quota=300000
gateway.apis.org.hrf.user.max-concurrency=5
gateway.apis.org.hrf.user.timeout=1500ms
gateway.apis.org.hrf.user.wait-timeout=100ms

# 参数校验规则
gateway.apis.org.hrf.user.params.id.required=true
gateway.apis.org.hrf.user.params.id.type=string   # string | number | integer | boolean ...
gateway.apis.org.hrf.user.params.id.pattern=[0-9]+
gateway.apis.org.hrf.user.params.id.min-length=1
gateway.apis.org.hrf.user.params.id.max-length=8
gateway.apis.org.hrf.user.params.id.min=1
gateway.apis.org.hrf.user.params.id.max=999
gateway.apis.org.hrf.user.params.id.allowed-values=a,b,c

# App 级规则（作用于该 App 的所有 API）
gateway.apps.app1.qps=100
gateway.apps.app1.monthly-quota=100000

# App + API 组合规则（优先级最高，限流/配额/并发桶按 app+api 隔离）
gateway.app-apis.app1.org.hrf.user.daily-quota=5000
```

规则合并顺序：`defaults -> app -> api -> app+api`，越具体优先级越高（仅覆盖非空字段）。
限流/配额/并发桶的 key 维度：配置了 `app+api` 规则则按 `app-api:{appId}:{apiName}` 隔离，否则配置了 `app` 规则则按 `app:{appId}`，否则按 `api:{apiName}`。

### 签名认证配置

```properties
gateway.auth.enabled=true
gateway.auth.clock-skew=300s
gateway.auth.nonce-ttl=600s
gateway.auth.encryption-key=your-aes-key

# 明文密钥
gateway.auth.apps.app1.secret=plain-secret
gateway.auth.apps.app1.allowed-apis=org.hrf.user,org.hrf.add
gateway.auth.apps.app1.enabled=true
gateway.auth.apps.app1.expires-at=1893456000000

# 或使用 AES-GCM 加密保存的密钥（encryption-key 经 SHA-256 派生为 128 位密钥）
# 密文格式：Base64(iv[12] || ciphertext || tag[16])
gateway.auth.apps.app2.secret-encrypted=<base64>
```

签名算法：`HMAC-SHA256(secret, appId + timestamp + nonce + method + params)`，结果小写十六进制。

`params` 槽位取值随请求模式变化：

- legacy query/form：原始 `params` 查询/表单字符串（与旧版完全一致）。
- JSON body：原始 JSON 请求体文本 `rawBody`（UTF-8 解码后的完整字符串，不做规范化、不含传输层 chunk 边界），即 `HMAC-SHA256(secret, appId + timestamp + nonce + method + rawBody)`。JSON 中空白、字段顺序、数字字面量的变化都会改变签名结果，客户端必须对实际发送的 body 原样签名。

请求头：

| Header | 说明 |
| --- | --- |
| `X-App-Id` | 应用标识 |
| `X-Timestamp` | Unix 时间戳（秒或毫秒，允许 ±clock-skew 偏差） |
| `X-Nonce` | 随机串，`nonce-ttl` 内不可重放 |
| `X-Signature` | HMAC-SHA256 签名 |

其中 `method` 为 API 名称；legacy 模式下 `params` 为原始 params 字符串（缺省为空串），JSON body 模式下为 `rawBody`。认证失败返回 401；App 不在授权 API 列表内返回 403。

### 运行期凭证管理（Admin API）

```properties
gateway.auth.state-file=./data/gateway-credentials.json  # 默认空：仅内存，重启丢失运行期修改
gateway.auth.encryption-key=your-aes-key                 # state-file 非空时必填，用于 AES-GCM 加密
gateway.auth.credential-cache-seconds=60                 # 默认 60；0 表示不包缓存；负数配置加载失败
gateway.auth.secret-min-length=16                        # 默认 16，合法范围 8..256
```

凭证管理 API 沿用 Admin 鉴权（`X-Admin-Token` 或兼容的 `?token=`、IP allowlist/CIDR；Admin disabled 一律 404）：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/gateway-admin/api/credentials` | 列出有效凭证（脱敏）；可选 `?includeRevoked=true` 包含已吊销项（`status=REVOKED`） |
| GET | `/gateway-admin/api/credentials/{appId}` | 查看单个凭证（脱敏）；tombstone 返回 200 + `REVOKED`，不存在 404 |
| POST | `/gateway-admin/api/credentials` | 创建动态凭证，响应一次性返回明文 `secret` |
| PUT | `/gateway-admin/api/credentials/{appId}` | 更新 `enabled` / `allowedApis` / `expiresAt`，保留原 secret，返回脱敏视图 |
| POST | `/gateway-admin/api/credentials/{appId}/rotate` | 轮换 secret（空 body 或 `{}` 自动生成），响应一次性返回新 `secret` |
| DELETE | `/gateway-admin/api/credentials/{appId}` | 吊销凭证（写 tombstone），重复 DELETE 幂等返回 200 + `REVOKED` |

创建示例（省略 `secret` 时自动生成 32 字节随机数的 Base64 URL-safe 无填充编码，固定 43 字符；也可显式传入长度 `secret-min-length..256`）：

```bash
curl -X POST 'http://localhost:8080/gateway-admin/api/credentials' \
  -H 'X-Admin-Token: change-me' \
  -H 'Content-Type: application/json; charset=UTF-8' \
  -d '{"appId":"app-a","allowedApis":["org.hrf.user"],"expiresAt":0}'
```

- 请求体限制：POST/PUT/rotate 带 body 时必须为 JSON Content-Type（`application/json` 或 `+json`，charset 若指定须为 UTF-8），读取上限复用 `gateway.http.max-body-bytes`（超限 413，非法 JSON/类型错误/未知字段 400，错误 Content-Type 415）。
- 视图字段：`appId, enabled, allowedApis, expiresAt, source, status, updatedAt, hasSecret`，**列表/详情/更新响应永远不含 `secret` 字段**；`source` 为 `CONFIG|DYNAMIC|EXTERNAL`，`status` 为 `ACTIVE|DISABLED|EXPIRED|REVOKED`。明文 secret 仅在创建/轮换响应中返回一次，请立即保存。
- 校验错误返回 400；创建已存在的非吊销凭证返回 409；目标不存在或对 tombstone 执行 PUT/rotate 返回 404；只读外部 `CredentialStore` 的写操作及旧 3 参 AdminServlet（未注入凭证服务）返回 501；已知路径不支持的方法返回 405。
- 合并优先级：`dynamicRecords`（运行期创建/修改/吊销 tombstone）优先于 `configBase`（`gateway.auth.apps.*`）。`refreshConfig()`/定时刷新只替换配置基线并清空凭证缓存，不会回滚动态修改与 tombstone；如需恢复已吊销 App，使用 POST 重新创建（新 secret）。
- 缓存：默认 `DynamicCredentialStore` 外包 `CachingCredentialStore`（TTL=`credential-cache-seconds`，最大 10000 项）；创建/更新/轮换/吊销成功后立即按 appId 失效，配置刷新后全部失效；`credential-cache-seconds=0` 时直接使用动态 store。
- 状态文件：`state-file` 非空时启动加载，`secret` 使用 `encryption-key` 经 AES-GCM 加密后写入 `secretEnc`，每次 mutation 先写同目录临时文件再原子替换；缺少 `encryption-key`、非法 JSON、不支持的 version、解密失败均导致启动失败（不会降级明文）；写入失败返回 500 且内存状态不变。文件尽量设置 POSIX `rw-------`，Windows 沿用默认 ACL，生产环境请配合磁盘加密或外部 `CredentialStore`。
- 无 `state-file` 时为纯内存模式，启动日志会给出 WARN 提示重启丢失运行期修改。本地 state-file 只保证单节点一致；多实例集群请通过 SPI 注入共享 `CredentialStore`（此时 engine 不读写 state-file，视图来源为 `EXTERNAL`）。
- 审计：所有凭证 mutation 无论成功/失败都记录审计事件（`timestamp, action, appId, remoteIp, result, error, changedFields, enabled, allowedApiCount, expiresAt, source`），默认通过 JUL logger `org.hrf.gateway.core.admin.audit` 输出 INFO 单行；绝不记录明文/密文 secret 或 Admin token；`ROTATE` 的 `changedFields=secret`。
- 轮换无新旧双密钥宽限期，旧 secret 立即失效，请协调客户端切换窗口；动态覆盖后配置中的同 appId 变更会被忽略，可通过视图 `source=DYNAMIC` 识别。

### Redis 分布式模式

```properties
gateway.mode=distributed
gateway.redis.host=127.0.0.1
gateway.redis.port=6379
gateway.redis.password=
gateway.redis.database=0
gateway.redis.timeout=2000ms
gateway.redis.key-prefix=gw:
gateway.redis.fail-open=true
gateway.redis.lease-ttl=30s
gateway.redis.heartbeat-interval=10s
```

- 分布式模式实现：`RedisNonceStore`、`RedisRateLimiter`、`RedisQuotaCounter`、`RedisConcurrencyLimiter`
- Redis 使用 `JedisPool` 懒连接，`standalone` 模式不会连接 Redis
- `fail-open=true` 时 Redis 故障降级放行（限流/配额/Nonce 等），`false` 时按失败处理
- 并发许可通过 Redis ZSET 租约实现，后台心跳自动续租，释放时移除成员

### 远程 HTTP 调用

```properties
gateway.apis.remote.echo.invoke-type=remote
gateway.apis.remote.echo.remote-url=http://127.0.0.1:9001/echo,http://127.0.0.1:9002/echo
gateway.apis.remote.echo.remote-method=POST
gateway.apis.remote.echo.remote-retries=1
gateway.apis.remote.echo.remote-connect-timeout=1000ms
gateway.apis.remote.echo.remote-read-timeout=3000ms
gateway.apis.remote.echo.circuit-breaker-failures=5
gateway.apis.remote.echo.circuit-breaker-reset=10s
```

- 远程调用支持多 URL 轮询与失败重试、按 URL 熔断
- POST/PUT/PATCH 请求体 JSON：`{"api":..., "params":..., "requestId":..., "appId":...}`
- GET 以查询参数 `api`、`params` 发送
- 若远端返回 `{"code":"200","data":...}` 统一结构，会自动解包 `data`；非 200 code 或 HTTP 错误按 503 处理

### 配置热刷新

```properties
gateway.config.refresh-interval=5s   # 0 或空表示关闭定时轮询
gateway.config.version=v1
```

- 定时轮询比较 `gateway.config.version`（分布式模式优先读取 Redis `gw:config:version`），版本变化时原子刷新规则与 API 定义
- 也可通过 `POST /gateway-admin/api/reload` 手动触发刷新
- 配置刷新只替换凭证配置基线，不会回滚运行期创建/修改的凭证或 tombstone；刷新后会清空凭证缓存

## 统一响应与错误码

| code | HTTP | 默认 message | 说明 |
| --- | --- | --- | --- |
| 200 | 200 | ok | 成功 |
| 400 | 400 | PARAM_ERROR | 参数缺失/类型/格式错误、params JSON 非法 |
| 401 | 401 | UNAUTHORIZED | 认证失败、签名/时间戳/Nonce 错误 |
| 403 | 403 | FORBIDDEN | 黑名单拦截、App 无接口权限 |
| 404 | 404 | API_NOT_FOUND | API 不存在 |
| 405 | 405 | METHOD_NOT_ALLOWED | 方法不允许 |
| 413 | 413 | PAYLOAD_TOO_LARGE | JSON 请求体超过 `gateway.http.max-body-bytes` |
| 415 | 415 | UNSUPPORTED_MEDIA_TYPE | 非 JSON Content-Type 且带 body，或 JSON 非 UTF-8 charset |
| 429 | 429 | RATE_LIMITED / QUOTA_EXCEEDED / CONCURRENCY_LIMIT | 限流/配额/并发超限 |
| 500 | 500 | INTERNAL_ERROR | 内部错误或业务异常 |
| 503 | 503 | SERVICE_UNAVAILABLE | 调用超时、远端调用失败 |

## 监控指标

`InMemoryMetricsCollector` 在内存中统计（不依赖 Prometheus/Micrometer）：

- 总请求数、成功/失败数、成功率、QPS、in-flight
- 延迟 p50/p95/p99/max（按秒级窗口聚合）
- 各结果类型计数（SUCCESS / AUTH_FAILED / FORBIDDEN / API_NOT_FOUND / PARAM_ERROR / RATE_LIMITED / QUOTA_EXCEEDED / CONCURRENCY_REJECTED / SYSTEM_ERROR）
- 按 API 维度的调用次数、失败数、延迟分位
- 最近请求日志（受容量限制的环形缓冲区）

## 构建与测试

```bash
mvn test
```

环境要求：JDK 8、Maven 3.x。所有单元测试与 Spring Boot 集成测试在 `standalone` 模式下运行，不需要 Redis 实例。

## 后续可扩展

- SPI 自定义实现见上文「SPI 自定义装配」
- 需要集群共享状态时切换 `gateway.mode=distributed` 并部署 Redis；多实例共享凭证可注入自定义 `CredentialStore`
