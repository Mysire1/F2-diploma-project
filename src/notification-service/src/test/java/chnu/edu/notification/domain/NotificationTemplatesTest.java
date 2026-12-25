package chnu.edu.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NotificationTemplatesTest {

    private static final UUID EVENT = new UUID(1, 1);

    @Test
    @DisplayName("SRS-FUN-19: tranche, trade and payout notifications address the right users with amounts in UAH")
    void templates() {
        UUID issuer = new UUID(2, 1);
        UUID buyer = new UUID(2, 2);
        UUID seller = new UUID(2, 3);
        UUID holder = new UUID(2, 4);

        Notification tranche = NotificationTemplates.trancheReleased(EVENT, issuer, new UUID(3, 1), 75_000_000);
        List<Notification> trade = NotificationTemplates.tradeSettled(EVENT, buyer, seller, new UUID(3, 2), 10,
                50_000);
        Notification payout = NotificationTemplates.payoutPaid(EVENT, holder, new UUID(3, 3), 3_334);

        assertThat(tranche.recipientId()).isEqualTo(issuer);
        assertThat(tranche.body()).contains("750 000,00 грн");
        assertThat(trade).extracting(Notification::recipientId).containsExactly(buyer, seller);
        assertThat(trade.get(0).body()).startsWith("Ви придбали 10").contains("500,00 грн");
        assertThat(trade.get(1).body()).startsWith("Ви продали 10");
        assertThat(payout.body()).contains("33,34 грн");
        assertThat(NotificationTemplates.money(5)).isEqualTo("0,05 грн");
        assertThat(NotificationTemplates.money(-123_456)).isEqualTo("-1 234,56 грн");
        assertThatThrownBy(() -> new Notification(EVENT, null, "s", "b")).isInstanceOf(NullPointerException.class);
    }
}
