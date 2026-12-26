package chnu.edu.ledger.adapter.in.web;

import chnu.edu.ledger.application.TrancheService;
import chnu.edu.ledger.application.port.TrancheRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HoldersController {

    private final TrancheService tranches;

    public HoldersController(TrancheService tranches) {
        this.tranches = tranches;
    }

    record Holder(UUID holderId, long shares) {
    }

    record HolderRegister(UUID instrumentId, Instant asOf, List<Holder> holders) {
    }

    @GetMapping("/internal/v1/instruments/{instrumentId}/holders")
    @PreAuthorize("hasRole('service')")
    HolderRegister holders(@PathVariable UUID instrumentId,
                           @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant asOf) {
        List<TrancheRepository.Holding> holdings = tranches.holders(instrumentId, asOf);
        return new HolderRegister(instrumentId, asOf, holdings.stream()
                .map(h -> new Holder(h.holderId(), h.shares())).toList());
    }
}
