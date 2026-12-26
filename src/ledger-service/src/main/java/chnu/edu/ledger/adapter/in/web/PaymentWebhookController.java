package chnu.edu.ledger.adapter.in.web;

import chnu.edu.common.problem.ProblemDetails;
import chnu.edu.ledger.application.InvestmentSagaOrchestrator;
import chnu.edu.ledger.domain.saga.PaymentStatus;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PaymentWebhookController {

    static final int MAX_BODY_BYTES = 16 * 1024;

    private final InvestmentSagaOrchestrator orchestrator;
    private final WebhookSignatureVerifier verifier;
    private final ObjectMapper objectMapper;
    private final ProblemResponses problems;

    public PaymentWebhookController(InvestmentSagaOrchestrator orchestrator, WebhookSignatureVerifier verifier,
                                    ObjectMapper objectMapper, ProblemResponses problems) {
        this.orchestrator = orchestrator;
        this.verifier = verifier;
        this.objectMapper = objectMapper;
        this.problems = problems;
    }

    @PostMapping(path = "/api/v1/webhooks/payments", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> handle(@RequestHeader("X-Signature") String signature,
                             @RequestHeader("X-Timestamp") long timestamp, @RequestBody byte[] body,
                             HttpServletRequest request) {
        if (body.length > MAX_BODY_BYTES) {
            return problem(request, HttpStatus.CONTENT_TOO_LARGE, "payload-too-large", "Тіло запиту завелике");
        }
        if (!verifier.verify(signature, timestamp, body)) {
            return problem(request, HttpStatus.UNAUTHORIZED, "invalid-signature",
                    "Недійсний підпис або застаріла мітка часу вебхука");
        }
        PaymentWebhookEvent event;
        try {
            event = objectMapper.readValue(body, PaymentWebhookEvent.class);
        } catch (JacksonException e) {
            event = null;
        }
        if (event == null || !event.complete()) {
            return problem(request, HttpStatus.BAD_REQUEST, "validation-error", "Некоректний запит");
        }
        orchestrator.handlePaymentResult(new InvestmentSagaOrchestrator.PaymentResult(event.eventId(),
                event.investmentId(), PaymentStatus.valueOf(event.status().name()), event.amountMinor()));
        return ResponseEntity.noContent().build();
    }

    private ResponseEntity<ProblemDetails> problem(HttpServletRequest request, HttpStatus status, String slug,
                                                   String title) {
        return problems.entity(request, status, slug, title, null, List.of(), HttpHeaders.EMPTY);
    }
}
