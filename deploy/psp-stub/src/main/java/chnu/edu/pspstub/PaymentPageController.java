package chnu.edu.pspstub;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

@RestController
class PaymentPageController {

    private final PaymentStore payments;
    private final WebhookSender webhooks;

    PaymentPageController(PaymentStore payments, WebhookSender webhooks) {
        this.payments = payments;
        this.webhooks = webhooks;
    }

    @GetMapping(value = "/pay/{paymentId}", produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<String> page(@PathVariable UUID paymentId) {
        return payments.byPaymentId(paymentId)
                .map(payment -> ResponseEntity.ok(html(payment)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(html(null)));
    }

    @PostMapping(value = "/pay/{paymentId}/confirm", produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<String> confirm(@PathVariable UUID paymentId) {
        return finish(paymentId, PaymentStatus.SUCCEEDED);
    }

    @PostMapping(value = "/pay/{paymentId}/decline", produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<String> decline(@PathVariable UUID paymentId) {
        return finish(paymentId, PaymentStatus.FAILED);
    }

    private ResponseEntity<String> finish(UUID paymentId, PaymentStatus result) {
        Payment payment = payments.byPaymentId(paymentId).orElse(null);
        if (payment == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(html(null));
        }
        Payment finished = payments.transition(payment, PaymentStatus.PENDING, result);
        if (finished.status() != result) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(html(finished));
        }
        webhooks.send(finished);
        return ResponseEntity.ok(html(finished));
    }

    private static String html(Payment payment) {
        StringBuilder page = new StringBuilder("""
                <!DOCTYPE html>
                <html lang="uk">
                <head><meta charset="utf-8"><title>Оплата (імітатор)</title></head>
                <body>
                """);
        if (payment == null) {
            page.append("<p>Платіж не знайдено</p>");
        } else {
            page.append("<h1>Оплата інвестиції</h1>")
                    .append("<p>Сума: ").append(payment.amountMinor() / 100).append(',')
                    .append(String.format("%02d", payment.amountMinor() % 100)).append(" грн</p>")
                    .append("<p>Статус: ").append(HtmlUtils.htmlEscape(payment.status().name())).append("</p>");
            if (payment.status() == PaymentStatus.PENDING) {
                String base = "/pay/" + payment.paymentId();
                page.append("<form method=\"post\" action=\"").append(base).append("/confirm\">")
                        .append("<button type=\"submit\">Оплатити</button></form>")
                        .append("<form method=\"post\" action=\"").append(base).append("/decline\">")
                        .append("<button type=\"submit\">Скасувати</button></form>");
            }
        }
        return page.append("</body></html>").toString();
    }
}
