# RoleGate · 基于 Spring Cloud Gateway 的按角色动态限流网关

在网关层按**角色**做动态限流：规则和计数全部存 Redis，页面上改完额度或新增角色后，
**下一次请求立即生效，无需重启网关**。匿名请求按客户端 IP 计数，命名角色按角色共享额度，
超限直接在网关返回 `429`，不打到下游服务。

## 技术栈

- Java 17、Spring Boot 3.3.5、Spring Cloud 2023.0.3（Gateway，WebFlux/Reactive）
- Spring Data Redis (Lettuce, Reactive) + Lua 脚本：单次 Redis 往返、原子计数
- 样例服务：Spring MVC + 原生 HTML/JS 单页（无外部前端依赖）
- Docker Compose：Redis 7 + 网关 + 样例服务

## 模块结构

```
RoleGate/
├── docker-compose.yml            # 一键拉起 redis / gateway / sample
├── docker/settings.xml           # 可选：Docker 构建用阿里云 Maven 镜像
├── pom.xml                       # 父 POM
├── rolegate-gateway/             # 网关：限流过滤器 + Lua + 规则管理 API
│   ├── Dockerfile
│   └── src/main/
│       ├── java/com/rolegate/gateway/
│       │   ├── config/           # 属性配置、Redis 配置
│       │   ├── ratelimit/        # 过滤器、限流器、规则服务、初始化器
│       │   └── web/              # 规则管理 REST 接口、全局异常处理
│       └── resources/
│           ├── application.yml
│           └── scripts/ratelimit.lua
└── rolegate-sample/              # 样例后端 + 测试页面
    ├── Dockerfile
    └── src/main/
        ├── java/com/rolegate/sample/web/EchoController.java
        └── resources/
             ├── application.yml
             └── static/index.html   # 规则管理 + 请求测试页面
```

## 快速开始（验收路径）

```bash
docker compose up --build
```

启动后：

| 组件 | 地址 |
| --- | --- |
| 网关入口（统一从这里进） | http://localhost:8080 |
| 测试控制台页面（经网关） | http://localhost:8080/app/ |
| 样例接口（经网关） | http://localhost:8080/app/api/echo |
| 规则管理 API（经网关，不限流） | http://localhost:8080/api/rules |
| Redis | localhost:6379 |

> 国内网络构建慢时，把两个 Dockerfile 里 `COPY docker/settings.xml ...` 那行注释打开，
> 即启用阿里云 Maven 镜像。

### 手动验收脚本

1. **匿名触发 429**：页面测试区身份选「（不传 X-Role）」，次数填 10，连发。
   匿名额度默认 5 次 / 10 秒，第 6 次起返回 `429`，响应头带 `Retry-After`。
2. **会员额度更高**：身份切到 `member`（默认 60 次 / 10 秒），同样连发，明显更难触发 429。
3. **改额度立即生效**：在规则表把 `anonymous` 额度从 5 改成 2，保存（写 Redis），
   **不重启**，直接再用匿名连发，第 3 次即 429。
4. **新增角色立即生效**：点「新增角色」建一个 `vip`，保存后测试区下拉立刻出现 `vip`，
   选择它连发，按新额度限流。
5. 也可用 curl 验证：

```bash
# 匿名（不带 X-Role，按 IP）
for i in $(seq 1 8); do curl -s -o /dev/null -w "%{http_code} " http://localhost:8080/app/api/echo; done
# 会员
for i in $(seq 1 8); do curl -s -o /dev/null -w "%{http_code} " -H "X-Role: member" http://localhost:8080/app/api/echo; done
```

## 限流设计

### 角色识别

- 从请求头 `X-Role` 读取角色（头名可在配置里改）。
- 没传或为空 → 视为 `anonymous`，限流主体为 `anonymous:{客户端IP}`，不同 IP 各自计数。
- 命名角色（`user` / `member` / 后续新增）→ 主体就是角色名，同角色共享额度。
- 携带了未配置的角色头 → 自动回退按匿名规则限流；匿名规则也缺失时返回 `503` 提示先配置。

### 计数与算法（固定窗口）

- 规则以 JSON 存在 Redis Hash `rolegate:ratelimit:rules`，field 是角色名。
- 计数 key：`rolegate:ratelimit:counter:{主体}:{窗口起点}`，TTL 为窗口 + 2 秒冗余。
- 每次请求执行 `ratelimit.lua`：`HGET` 取规则 → 按 `floor(now/window)*window` 对齐到窗口起点
  → `GET` 判断 → `INCR` 计数（首次 `EXPIRE`）。全程一次 RTT、原子，不会超发。
- 窗口内额度用尽返回 429，并带 `Retry-After`（距窗口结束秒数）。

### 动态生效原理

过滤器**不缓存任何规则**，每个请求都让 Lua 实时 `HGET` Redis。管理接口 `PUT/POST/DELETE`
直接改 Redis Hash，因此保存后下一个请求读到的就是新规则，天然无需重启、无需通知刷新。

### 容错

- Redis 故障时限流过滤器 **fail-open 放行**并打 warn 日志，避免限流组件拖垮整站。
- 启动时若 Redis 不可用，默认规则初始化只告警不退出，Redis 恢复后自动恢复。

## 规则管理 API

Base URL：`http://localhost:8080/api/rules`（该路径已排除限流）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/rules` | 列出全部角色规则 |
| GET | `/api/rules/{role}` | 查单个角色 |
| POST | `/api/rules` | 新增角色（重名返回 409） |
| PUT | `/api/rules/{role}` | 修改（不存在则创建） |
| DELETE | `/api/rules/{role}` | 删除角色 |
| POST | `/api/rules/{role}/reset` | 清空该角色当前窗口计数器 |
| POST | `/api/rules/reset` | 清空全部计数器 |

规则字段：

```json
{
  "role": "member",
  "description": "会员用户",
  "limit": 60,
  "windowSeconds": 10,
  "enabled": true
}
```

`enabled=false` 时该角色完全放行；删除角色后其请求回退按匿名规则限流。

## 默认角色（首次启动写入，已存在不覆盖）

| 角色 | 额度 | 窗口 | 说明 |
| --- | --- | --- | --- |
| `anonymous` | 5 | 10 秒 | 未登录，按客户端 IP |
| `user` | 20 | 10 秒 | 普通登录用户 |
| `member` | 60 | 10 秒 | 会员 |

## 本地开发（不用 Docker）

需要本机有 Redis（默认 localhost:6379），然后：

```bash
mvn spring-boot:run -pl rolegate-sample       # 样例服务 :8081
mvn spring-boot:run -pl rolegate-gateway      # 网关 :8080
```

## 测试

```bash
mvn test
```

覆盖 77 个用例，包含：配置属性与路径匹配、固定窗口分桶纯函数、Lua 脚本资源与关键指令、
限流器状态映射、Redis 规则服务（mock Hash/Scan）、全局过滤器（角色识别/429/排除路径/
回退/降级）、管理接口切片测试、样例控制器 MockMvc 测试。
