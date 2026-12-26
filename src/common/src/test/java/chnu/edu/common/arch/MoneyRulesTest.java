package chnu.edu.common.arch;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MoneyRulesTest {

    record FloatingPayment(double amountMinor) {
    }

    record DecimalPrice(BigDecimal sharePrice) {
    }

    record IntMinor(int totalMinor) {
    }

    record LongPayment(long amountMinor, Long feeMinor, double volatility) {
    }

    @Test
    @DisplayName("SRS-NFR-DATA-01: money fields of type double, BigDecimal or int are reported")
    void reportsViolations() {
        JavaClasses classes = new ClassFileImporter().importClasses(FloatingPayment.class, DecimalPrice.class,
                IntMinor.class);

        assertThat(MoneyRules.NO_FLOATING_MONEY.evaluate(classes).hasViolation()).isTrue();
        assertThat(MoneyRules.MINOR_UNITS_ARE_LONG.evaluate(classes).hasViolation()).isTrue();
    }

    @Test
    @DisplayName("SRS-NFR-DATA-01: long kopecks and non-money doubles pass")
    void acceptsLongKopecks() {
        JavaClasses classes = new ClassFileImporter().importClasses(LongPayment.class);

        assertThat(MoneyRules.NO_FLOATING_MONEY.evaluate(classes).hasViolation()).isFalse();
        assertThat(MoneyRules.MINOR_UNITS_ARE_LONG.evaluate(classes).hasViolation()).isFalse();
    }

    @Test
    @DisplayName("SRS-NFR-DATA-01: production code of common and matching-core keeps money in long kopecks")
    void checksCoreModules() {
        JavaClasses classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("chnu.edu.common.money", "chnu.edu.common.event", "chnu.edu.matching");

        MoneyRules.NO_FLOATING_MONEY.check(classes);
        MoneyRules.MINOR_UNITS_ARE_LONG.check(classes);
    }
}
