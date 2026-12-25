package chnu.edu.observability;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;

public final class OutboxBacklogMetrics {

    public static final String METRIC = "outbox.backlog";
    private static final Pattern TABLE = Pattern.compile("^[a-z_]{1,63}$");

    private OutboxBacklogMetrics() {
    }

    public static Gauge register(MeterRegistry registry, JdbcTemplate jdbc, String table) {
        if (!TABLE.matcher(table).matches()) {
            throw new IllegalArgumentException("Illegal outbox table name " + table);
        }
        String sql = "SELECT count(*) FROM " + table + " WHERE published_at IS NULL";
        return Gauge.builder(METRIC, jdbc, template -> {
                    Long count = template.queryForObject(sql, Long.class);
                    return count == null ? 0 : count;
                })
                .description("Outbox events waiting for publication")
                .tag("table", table)
                .register(registry);
    }
}
