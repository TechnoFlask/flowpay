package io.github.technoflask.flowpay.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Package boundaries every service shares (ADR-0005). Role sub-packages make classes public, so the
 * compiler no longer guards them. A service runs these with {@code ArchTests.in(...)} and adds its
 * own feature rules next to them.
 */
public final class ArchitectureRules {

    /** Where the jooq-codegen convention plugin puts each service's generated classes. */
    public static final String GENERATED_JOOQ = "io.github.technoflask.flowpay.*.jooq..";

    @ArchTest
    public static final ArchRule domainIsPlainJava =
            noClasses()
                    .that()
                    .resideInAPackage("..domain..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage("org.springframework..", "org.jooq..", GENERATED_JOOQ)
                    .because("the domain is plain Java, unit-tested without mocks (ADR-0005)")
                    // Services grow their domain packages feature by feature.
                    .allowEmptyShould(true);

    @ArchTest
    public static final ArchRule onlyPersistenceUsesGeneratedJooq =
            noClasses()
                    .that()
                    .resideOutsideOfPackages("..persistence..", GENERATED_JOOQ)
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage(GENERATED_JOOQ)
                    .because("only persistence maps between domain objects and rows (ADR-0005)");

    private ArchitectureRules() {}
}
