package chnu.edu.matching.service;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import chnu.edu.common.arch.MoneyRules;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "chnu.edu.matching", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule inboundAdaptersDoNotUseOutboundAdapters = noClasses()
            .that().resideInAPackage("..adapter.in..")
            .should().dependOnClassesThat().resideInAPackage("..adapter.out..");

    @ArchTest
    static final ArchRule applicationDoesNotDependOnAdapters = noClasses()
            .that().resideInAPackage("..service.application..")
            .should().dependOnClassesThat().resideInAPackage("..adapter..");

    @ArchTest
    static final ArchRule applicationDoesNotDependOnSpring = noClasses()
            .that().resideInAPackage("..service.application..")
            .should().dependOnClassesThat().resideInAPackage("org.springframework..");

    @ArchTest
    static final ArchRule engineCoreDoesNotDependOnSpringOrService = noClasses()
            .that().resideInAPackage("chnu.edu.matching")
            .or().resideInAPackage("chnu.edu.matching.command..")
            .or().resideInAPackage("chnu.edu.matching.event..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "chnu.edu.matching.service..");

    @ArchTest
    static final ArchRule minorUnitsAreLong = MoneyRules.MINOR_UNITS_ARE_LONG;

    @ArchTest
    static final ArchRule noFloatingMoney = MoneyRules.NO_FLOATING_MONEY;
}
