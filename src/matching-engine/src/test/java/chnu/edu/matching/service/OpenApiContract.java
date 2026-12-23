package chnu.edu.matching.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.model.Request;
import com.atlassian.oai.validator.model.SimpleResponse;
import com.atlassian.oai.validator.report.ValidationReport;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Перевірка відповідей сервісу на відповідність контракту {@code docs/api/openapi.yaml}. */
public final class OpenApiContract {

    private static final OpenApiInteractionValidator VALIDATOR = OpenApiInteractionValidator
            .createForSpecificationUrl(Path.of(System.getProperty("openapi.spec")).toUri().toString())
            .build();

    private OpenApiContract() {
    }

    public static void assertResponseMatches(Request.Method method, String path, int status, String contentType,
                                             String body, Map<String, List<String>> headers) {
        SimpleResponse.Builder response = SimpleResponse.Builder.status(status);
        if (contentType != null) {
            response.withContentType(contentType);
        }
        if (body != null && !body.isEmpty()) {
            response.withBody(body);
        }
        headers.forEach((name, values) -> response.withHeader(name, values));
        ValidationReport report = VALIDATOR.validateResponse(path, method, response.build());
        assertThat(report.getMessages()).as("contract violations for %s %s -> %d", method, path, status).isEmpty();
    }
}
