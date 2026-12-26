package chnu.edu.common.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.lang.ArchRule;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;

public final class MoneyRules {

    private static final Set<String> FLOATING = Set.of("double", "float", Double.class.getName(),
            Float.class.getName(), BigDecimal.class.getName());

    private static final DescribedPredicate<JavaField> MONEY_NAMED = DescribedPredicate.describe(
            "named like a money amount", field -> {
                String name = field.getName().toLowerCase(Locale.ROOT);
                return name.endsWith("minor") || name.contains("amount") || name.contains("price")
                        || name.contains("money") || name.contains("balance");
            });

    private static final DescribedPredicate<JavaClass> FLOATING_TYPE = DescribedPredicate.describe(
            "double, float or BigDecimal", type -> FLOATING.contains(type.getName()));

    public static final ArchRule MINOR_UNITS_ARE_LONG = fields()
            .that().haveNameMatching(".*Minor")
            .should().haveRawType(long.class).orShould().haveRawType(Long.class)
            .because("SRS-NFR-DATA-01: money is stored as long kopecks")
            .allowEmptyShould(true);

    public static final ArchRule NO_FLOATING_MONEY = noFields()
            .that(MONEY_NAMED).should().haveRawType(FLOATING_TYPE)
            .because("SRS-NFR-DATA-01: double, float and BigDecimal are forbidden for money")
            .allowEmptyShould(true);

    private MoneyRules() {
    }
}
