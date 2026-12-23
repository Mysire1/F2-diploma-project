package chnu.edu.campaign.adapter.out.redis;

import chnu.edu.campaign.application.port.RemainingStore;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Залишки кампаній у Redis (2.7.4): атомарне резервування скриптом {@code reserve.lua}, який Spring
 * завантажує один раз і викликає за SHA ({@code EVALSHA}); ідентифікатори передаються лише через
 * {@code KEYS} і {@code ARGV} (2.4.4).
 */
@Component
class RedisRemainingStore implements RemainingStore {

    static final Duration RESERVATION_TTL = Duration.ofSeconds(900);

    private final StringRedisTemplate redis;
    private final DefaultRedisScript<Long> reserveScript;

    RedisRemainingStore(StringRedisTemplate redis) {
        this.redis = redis;
        this.reserveScript = new DefaultRedisScript<>();
        this.reserveScript.setLocation(new ClassPathResource("redis/reserve.lua"));
        this.reserveScript.setResultType(Long.class);
    }

    static String remainingKey(UUID campaignId) {
        return "campaign:" + campaignId + ":remaining";
    }

    static String reservationKey(UUID investmentId) {
        return "reservation:" + investmentId;
    }

    @Override
    public ReserveResult reserve(UUID campaignId, UUID investmentId, UUID investorId, long amountMinor) {
        Long result = redis.execute(reserveScript, List.of(remainingKey(campaignId), reservationKey(investmentId)),
                Long.toString(amountMinor), campaignId.toString(), investorId.toString(),
                Long.toString(RESERVATION_TTL.toSeconds()));
        if (result == null || result == -1) {
            return ReserveResult.MISSING;
        }
        return result == 1 ? ReserveResult.RESERVED : ReserveResult.INSUFFICIENT;
    }

    @Override
    public void release(UUID campaignId, long amountMinor) {
        redis.opsForValue().increment(remainingKey(campaignId), amountMinor);
    }

    @Override
    public void clearReservation(UUID investmentId) {
        redis.delete(reservationKey(investmentId));
    }

    @Override
    public void initialize(UUID campaignId, long remainingMinor) {
        redis.opsForValue().setIfAbsent(remainingKey(campaignId), Long.toString(remainingMinor));
    }

    @Override
    public Long current(UUID campaignId) {
        String value = redis.opsForValue().get(remainingKey(campaignId));
        return value == null ? null : Long.parseLong(value);
    }

    @Override
    public Map<UUID, Long> liveReservations(UUID campaignId) {
        Map<UUID, Long> result = new HashMap<>();
        try (Cursor<String> keys = redis.scan(ScanOptions.scanOptions().match("reservation:*").count(500).build())) {
            while (keys.hasNext()) {
                String key = keys.next();
                Map<Object, Object> hash = redis.opsForHash().entries(key);
                if (campaignId.toString().equals(hash.get("campaignId"))) {
                    result.put(UUID.fromString(key.substring("reservation:".length())),
                            Long.parseLong((String) hash.get("amountMinor")));
                }
            }
        }
        return result;
    }

    @Override
    public void adjust(UUID campaignId, long deltaMinor) {
        redis.opsForValue().increment(remainingKey(campaignId), deltaMinor);
    }
}
