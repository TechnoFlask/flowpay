package io.github.technoflask.flowpay.platform.authz;

import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import java.time.Clock;

@AnalyzeClasses(packagesOf = Policy.class, importOptions = ImportOption.DoNotIncludeTests.class)
class AuthzArchitectureTest {

    @ArchTest
    static final ArchRule policiesArePure =
            noClasses()
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage("org.springframework..", "org.jooq..", "jakarta..")
                    .orShould()
                    .dependOnClassesThat()
                    .areAssignableTo(Clock.class)
                    .orShould()
                    .callMethodWhere(target(name("now")))
                    .because("policies decide only on what their context carries (ADR-0010)");
}
