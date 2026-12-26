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
