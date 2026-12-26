package chnu.edu.common.problem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chnu.edu.common.problem.ProblemDetails.FieldError;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProblemDetailsTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

    @Test
    void buildsProblemWithTypeUnderProblemsBase() {
        ProblemDetails problem = ProblemDetails.of("insufficient-remaining", "Сума перевищує залишок кампанії", 422)
                .withDetail("Доступний залишок: 1500,00 грн")
                .withInstance("/api/v1/campaigns/0190a6f2-0000-7000-8000-000000000001/investments")
                .withTraceId(TRACE_ID);

        assertThat(problem.type()).isEqualTo("https://api.crowdinvest.local/problems/insufficient-remaining");
        assertThat(problem.status()).isEqualTo(422);
        assertThat(problem.detail()).isEqualTo("Доступний залишок: 1500,00 грн");
        assertThat(problem.instance()).endsWith("/investments");
        assertThat(problem.traceId()).isEqualTo(TRACE_ID);
        assertThat(problem.errors()).isEmpty();
    }

    @Test
    @DisplayName("SRS-NFR-SEC-05: validation problem carries field errors")
    void carriesFieldErrorsForBadRequest() {
        List<FieldError> errors = new ArrayList<>(List.of(new FieldError("amountMinor", "must be >= 100000")));
        ProblemDetails problem = ProblemDetails.of("validation-error", "Некоректний запит", 400).withErrors(errors);
        errors.clear();

        assertThat(problem.errors()).containsExactly(new FieldError("amountMinor", "must be >= 100000"));
        assertThat(ProblemDetails.MEDIA_TYPE).isEqualTo("application/problem+json");
    }

    @Test
    void rejectsInvalidValues() {
        assertThatThrownBy(() -> ProblemDetails.of("Bad Slug", "t", 400)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ProblemDetails.of(null, "t", 400)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ProblemDetails.of("ok", "t", 200)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ProblemDetails.of("ok", "t", 600)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ProblemDetails.of("ok", "t", 500).withTraceId("NOT-A-TRACE"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FieldError(null, "m")).isInstanceOf(NullPointerException.class);
    }
}
