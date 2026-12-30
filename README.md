# api-gateway

一个基于 Spring / Servlet 的 HTTP API 网关，即插即用。包含以下模块：

- `design`：网关核心模型、SPI 接口与异常定义
- `api-gateway-core`：网关核心实现（认证、限流、配额、并发控制、调用器、监控等）
- `api-gateway-test`：Spring Boot 示例与集成测试

## 功能特性

- 统一响应结构：`{"code":"200","message":"ok","data":...,"requestId":"..."}`，HTTP 状态码与错误码一致（200/400/401/403/404/405/429/500/503）
- API 扫描与注册：`@MappingApi` 自动发现，启动时检测重复 API 名称，配置热刷新（原子替换快照）
- 调用前处理链（按 order）：黑名单 -> 签名认证 -> 访问限流/配额 -> 并发控制 -> 参数校验
- 调用后处理链：并发许可释放、指标采集
- 本地直接调用 Spring Bean，或通过 HTTP 远程调用（轮询、重试、熔断）
- 访问控制：令牌桶 QPS 限流、日/月配额、并发控制、IP/App 黑白名单、白名单跳过限流
- 签名认证：AppId + HMAC-SHA256，支持时间戳过期校验、Nonce 防重放、密钥 AES-GCM 加密配置、吊销/有效期/接口授权
- 运行模式：
  - `standalone`（默认）：完全本地内存实现，**不依赖 Redis**
  - `distributed`：使用 Redis 实现 Nonce、限流、配额、并发租约（Lua 原子脚本 + 心跳续租）
- 监控管理：内置自包含静态监控页面（无 CDN 依赖）与 JSON API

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

### 3. 调用方式

所有请求通过 Servlet 的 `method`（API 名称）与 `params`（JSON 对象字符串）传参，支持 `GET/POST` 等 HTTP 方法。例如：

```bash
curl 'http://localhost:8080/api?method=org.hrf.add&params=%7B%22a%22%3A3%2C%22b%22%3A4%7D'
```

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
```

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

请求头：

| Header | 说明 |
| --- | --- |
| `X-App-Id` | 应用标识 |
| `X-Timestamp` | Unix 时间戳（秒或毫秒，允许 ±clock-skew 偏差） |
| `X-Nonce` | 随机串，`nonce-ttl` 内不可重放 |
| `X-Signature` | HMAC-SHA256 签名 |

其中 `method` 为 API 名称，`params` 为原始 params 字符串（缺省为空串）。认证失败返回 401；App 不在授权 API 列表内返回 403。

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

## 统一响应与错误码

| code | HTTP | 默认 message | 说明 |
| --- | --- | --- | --- |
| 200 | 200 | ok | 成功 |
| 400 | 400 | PARAM_ERROR | 参数缺失/类型/格式错误、params JSON 非法 |
| 401 | 401 | UNAUTHORIZED | 认证失败、签名/时间戳/Nonce 错误 |
| 403 | 403 | FORBIDDEN | 黑名单拦截、App 无接口权限 |
| 404 | 404 | API_NOT_FOUND | API 不存在 |
| 405 | 405 | METHOD_NOT_ALLOWED | 方法不允许 |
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

- 将 `api-gateway-core` 中 `Invoker`、`MetricsCollector`、`CredentialStore` 等 SPI 替换为自定义实现
- 需要集群共享状态时切换 `gateway.mode=distributed` 并部署 Redis
