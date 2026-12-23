package chnu.edu.matching.service.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chnu.edu.matching.OrderType;
import chnu.edu.matching.Side;
import chnu.edu.matching.command.CancelOrder;
import chnu.edu.matching.command.PlaceOrder;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CommandMessageTest {

    private static final Instant T0 = Instant.parse("2027-01-10T10:00:00Z");

    @Test
    void roundTripsCommands() {
        PlaceOrder limit = PlaceOrder.limit(new UUID(9, 1), new UUID(7, 1), Side.BUY, 52_000, 10, T0);
        PlaceOrder market = PlaceOrder.market(new UUID(9, 2), new UUID(7, 1), Side.SELL, 3, T0);
        CancelOrder cancel = new CancelOrder(new UUID(9, 1), new UUID(7, 1));

        assertThat(CommandMessage.of(limit).toCommand()).isEqualTo(limit);
        assertThat(CommandMessage.of(market).priceMinor()).isNull();
        assertThat(CommandMessage.of(market).toCommand()).isEqualTo(market);
        assertThat(CommandMessage.of(cancel).toCommand()).isEqualTo(cancel);
    }

    @Test
    void rejectsUnknownSchemaOrMissingFields() {
        UUID id = new UUID(9, 1);
        UUID owner = new UUID(7, 1);

        assertThatThrownBy(() -> new CommandMessage(2, CommandMessage.Type.CANCEL, id, owner, null, null, null, null,
                null).toCommand()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CommandMessage(1, null, id, owner, null, null, null, null, null).toCommand())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CommandMessage(1, CommandMessage.Type.PLACE, id, owner, Side.BUY,
                OrderType.LIMIT, 1L, null, T0).toCommand()).isInstanceOf(IllegalArgumentException.class);
    }
}
