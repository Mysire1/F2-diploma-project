package chnu.edu.notification;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import chnu.edu.common.arch.MoneyRules;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "chnu.edu.notification", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule inboundDoesNotUseOutbound = noClasses().that().resideInAPackage("..adapter.in..")
            .should().dependOnClassesThat().resideInAPackage("..adapter.out..");

    @ArchTest
    static final ArchRule inboundDoesNotUseRepositories = noClasses().that().resideInAPackage("..adapter.in..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework.data..", "jakarta.persistence..");

    @ArchTest
    static final ArchRule coreDoesNotDependOnSpring = noClasses()
            .that().resideInAnyPackage("..notification.domain..", "..notification.application..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "jakarta.persistence..");

    @ArchTest
    static final ArchRule coreDoesNotDependOnAdapters = noClasses()
            .that().resideInAnyPackage("..notification.domain..", "..notification.application..")
            .should().dependOnClassesThat().resideInAPackage("..adapter..");

    @ArchTest
    static final ArchRule minorUnitsAreLong = MoneyRules.MINOR_UNITS_ARE_LONG;

    @ArchTest
    static final ArchRule noFloatingMoney = MoneyRules.NO_FLOATING_MONEY;
}
