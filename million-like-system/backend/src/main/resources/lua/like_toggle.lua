-- ============================================================================
-- Redis 原子点赞 / 取消点赞 Lua 脚本（Cluster 安全）
-- 所有 Key 均带相同 hash tag {bizType:targetId}，保证在同一 slot 上原子执行
--
-- KEYS[1]: 分片点赞关系 Set Key, 如 like:users:{POST:1}:{shard}
-- KEYS[2]: 计数存量基线 Key, 如 like:count:{POST:1}
-- KEYS[3..]: 各计数分片增量 Key, 如 like:delta:{POST:1}:{countShard}
-- ARGV[1]: userId
-- ARGV[2]: action ("1" = 点赞, "0" = 取消点赞)
-- ARGV[3]: 本次操作命中的计数分片下标 (从 0 开始，对应 KEYS[3 + idx])
--
-- 计数 = 基线 + 各分片增量之和；单次脚本内完成写操作并聚合返回精确总数，
-- 消除计数 HotKey 的同时保持单 RTT。分片增量允许为负（基线已含历史点赞）。
--
-- 返回数组: {changed (0|1), liked (0|1), currentCount}
-- ============================================================================
local userSetKey = KEYS[1]
local baseKey = KEYS[2]
local userId = ARGV[1]
local action = tonumber(ARGV[2])
local deltaKeyIndex = tonumber(ARGV[3]) + 3

local exists = redis.call('SISMEMBER', userSetKey, userId)
local changed = 0
local liked = 0

if action == 1 then
    liked = 1
    if exists == 0 then
        redis.call('SADD', userSetKey, userId)
        redis.call('INCR', KEYS[deltaKeyIndex])
        changed = 1
    end
else
    if exists == 1 then
        redis.call('SREM', userSetKey, userId)
        redis.call('DECR', KEYS[deltaKeyIndex])
        changed = 1
    end
end

local total = tonumber(redis.call('GET', baseKey) or '0')
for i = 3, #KEYS do
    total = total + tonumber(redis.call('GET', KEYS[i]) or '0')
end
if total < 0 then
    total = 0
end

return {changed, liked, total}
