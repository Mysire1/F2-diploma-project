package chnu.edu.portfolio.adapter.in.web;

import chnu.edu.portfolio.application.PortfolioService;
import chnu.edu.portfolio.domain.RiskQuestionnaire;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PortfolioController {

    private final PortfolioService portfolio;

    public PortfolioController(PortfolioService portfolio) {
        this.portfolio = portfolio;
    }

    @GetMapping("/api/v1/risk-questionnaire")
    @PreAuthorize("hasRole('investor')")
    PortfolioDtos.Questionnaire questionnaire() {
        return new PortfolioDtos.Questionnaire(RiskQuestionnaire.VERSION, RiskQuestionnaire.QUESTIONS);
    }

    @GetMapping("/api/v1/risk-profile")
    @PreAuthorize("hasRole('investor')")
    ResponseEntity<?> profile(@AuthenticationPrincipal Jwt jwt) {
        return portfolio.profile(UUID.fromString(jwt.getSubject()))
                .<ResponseEntity<?>>map(stored -> ResponseEntity.ok(PortfolioDtos.RiskProfile.of(stored)))
                .orElseThrow(() -> new RiskProfileNotFoundException("Risk profile not found"));
    }

    @PutMapping("/api/v1/risk-profile")
    @PreAuthorize("hasRole('investor')")
    PortfolioDtos.RiskProfile answer(@AuthenticationPrincipal Jwt jwt,
                                     @Valid @RequestBody PortfolioDtos.RiskAnswers request) {
        return PortfolioDtos.RiskProfile.of(portfolio.answer(UUID.fromString(jwt.getSubject()), request.answers()));
    }

    @PostMapping("/api/v1/portfolio-proposals")
    @PreAuthorize("hasRole('investor')")
    PortfolioDtos.Proposal propose(@AuthenticationPrincipal Jwt jwt,
                                   @Valid @RequestBody PortfolioDtos.ProposalRequest request) {
        return PortfolioDtos.Proposal.of(portfolio.propose(UUID.fromString(jwt.getSubject()), request.amountMinor()));
    }
}
