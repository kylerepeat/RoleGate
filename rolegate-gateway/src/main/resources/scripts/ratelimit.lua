-- 按角色固定窗口限流脚本（单次往返、原子执行）
--
-- KEYS[1] = 规则 Hash 的 key（如 rolegate:ratelimit:rules）
-- ARGV[1] = 角色标识
-- ARGV[2] = 计数 key 前缀（如 rolegate:ratelimit:counter:）
-- ARGV[3] = 限流主体（匿名角色为 anonymous:{ip}，命名角色为角色名）
-- ARGV[4] = 当前时间（秒）
-- ARGV[5] = 计数 key 的 TTL 冗余秒数
--
-- 计数 key = 前缀 + 主体 + ":" + 窗口起点，保证同一固定窗口内共享一个计数器
--
-- 返回：{状态码, 剩余额度, 建议重试秒数, 窗口额度, 窗口秒数}
--   状态码 0 = 放行
--   状态码 1 = 已超限（429）
--   状态码 2 = 该角色没有配置规则（由调用方决定降级策略）
--   状态码 3 = 规则已禁用，直接放行
local rulesKey = KEYS[1]
local role = ARGV[1]
local keyPrefix = ARGV[2]
local subject = ARGV[3]
local now = tonumber(ARGV[4])
local ttlExtra = tonumber(ARGV[5])

local raw = redis.call('HGET', rulesKey, role)
if not raw then
    return {2, 0, 0, 0, 0}
end

local rule = cjson.decode(raw)
local limit = tonumber(rule.limit)
local window = tonumber(rule.windowSeconds)

if rule.enabled == false then
    return {3, -1, 0, limit, window}
end

-- 固定窗口起点：按 window 把当前时间对齐，窗口内所有请求命中同一个计数 key
local bucketStart = math.floor(now / window) * window
local counterKey = keyPrefix .. subject .. ":" .. tostring(bucketStart)

local current = tonumber(redis.call('GET', counterKey) or '0')
if current >= limit then
    local retryAfter = window - (now - bucketStart)
    if retryAfter < 1 then
        retryAfter = 1
    end
    return {1, 0, retryAfter, limit, window}
end

local count = redis.call('INCR', counterKey)
if count == 1 then
    redis.call('EXPIRE', counterKey, window + ttlExtra)
end
return {0, limit - count, 0, limit, window}
