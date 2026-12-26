package chnu.edu.notification.domain;

import java.util.List;
import java.util.UUID;

public final class NotificationTemplates {

    private NotificationTemplates() {
    }

    public static Notification trancheReleased(UUID eventId, UUID issuerId, UUID campaignId, long amountMinor) {
        return new Notification(eventId, issuerId, "Транш вивільнено",
                "Після підтвердження етапу робіт на ваш рахунок вивільнено транш " + money(amountMinor)
                        + " за кампанією " + campaignId + ".");
    }

    public static List<Notification> tradeSettled(UUID eventId, UUID buyerId, UUID sellerId, UUID instrumentId,
                                                  long quantity, long priceMinor) {
        String details = quantity + " част. інструмента " + instrumentId + " за ціною " + money(priceMinor)
                + " за частку";
        return List.of(
                new Notification(eventId, buyerId, "Угоду виконано", "Ви придбали " + details + "."),
                new Notification(eventId, sellerId, "Угоду виконано", "Ви продали " + details + "."));
    }

    public static Notification payoutPaid(UUID eventId, UUID holderId, UUID campaignId, long amountMinor) {
        return new Notification(eventId, holderId, "Нараховано виплату",
                "Вам нараховано виплату " + money(amountMinor) + " з розподілу прибутку кампанії " + campaignId
                        + ".");
    }

    static String money(long amountMinor) {
        long abs = Math.abs(amountMinor);
        StringBuilder hryvnias = new StringBuilder(Long.toString(abs / 100));
        for (int i = hryvnias.length() - 3; i > 0; i -= 3) {
            hryvnias.insert(i, ' ');
        }
        return (amountMinor < 0 ? "-" : "") + hryvnias + "," + String.format("%02d", abs % 100) + " грн";
    }
}
