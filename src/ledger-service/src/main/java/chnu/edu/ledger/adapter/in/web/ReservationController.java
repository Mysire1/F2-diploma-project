package chnu.edu.ledger.adapter.in.web;

import chnu.edu.ledger.application.SettlementService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Внутрішні операції {@code createReservation} (API-INT-01) і {@code releaseReservation} (API-INT-02);
 * доступні лише сервісному обліковому запису з роллю {@code service} (2.4.3). Контролер не звертається до
 * репозиторіїв: усі зміни стану виконує {@link SettlementService} (2.3).
 */
@RestController
@RequestMapping("/internal/v1/reservations")
public class ReservationController {

    private final SettlementService settlement;

    public ReservationController(SettlementService settlement) {
        this.settlement = settlement;
    }

    @PostMapping
    @PreAuthorize("hasRole('service')")
    public ResponseEntity<ReservationResponse> create(@Valid @RequestBody CreateReservationRequest request) {
        SettlementService.ReservationResult result = settlement.reserve(request.orderId(), request.ownerId(),
                request.instrumentId(), request.side().name(), request.amount());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ReservationResponse.of(result.reservation()));
    }

    @DeleteMapping("/{orderId}")
    @PreAuthorize("hasRole('service')")
    public ReservationResponse release(@PathVariable UUID orderId) {
        return ReservationResponse.of(settlement.release(orderId));
    }
}
