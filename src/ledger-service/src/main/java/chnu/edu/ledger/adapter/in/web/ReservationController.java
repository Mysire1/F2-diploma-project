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
