-- Atomic reservation of a campaign remaining amount (2.7.4, SRS-FUN-04).
-- KEYS[1] = campaign:{id}:remaining, KEYS[2] = reservation:{investmentId}
-- ARGV[1] = amountMinor, ARGV[2] = campaignId, ARGV[3] = investorId, ARGV[4] = TTL seconds
-- Returns 1 on success, 0 when the remaining amount is insufficient, -1 when the campaign key is missing.
local remaining = redis.call('GET', KEYS[1])
if not remaining then
    return -1
end
if tonumber(remaining) < tonumber(ARGV[1]) then
    return 0
end
redis.call('DECRBY', KEYS[1], ARGV[1])
redis.call('HSET', KEYS[2], 'campaignId', ARGV[2], 'investorId', ARGV[3], 'amountMinor', ARGV[1])
redis.call('EXPIRE', KEYS[2], ARGV[4])
return 1
