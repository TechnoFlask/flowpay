package io.github.technoflask.flowpay.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.codeUnits;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;

/**
 * Package boundaries every service shares (ADR-0005). Role sub-packages make classes public, so the
 * compiler no longer guards them. A service runs these with {@code ArchTests.in(...)} and adds its
 * own feature rules next to them.
 */
public final class ArchitectureRules {

    /** Where the jooq-codegen convention plugin puts each service's generated classes. */
    public static final String GENERATED_JOOQ = "io.github.technoflask.flowpay.*.jooq..";

    private static final String AUTHZ = "io.github.technoflask.flowpay.platform.authz..";
    private static final String AUTHORIZER = "io.github.technoflask.flowpay.platform.Authorizer";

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

    /**
     * Persistence returns facts from the database; the use case decides what an authorization
     * policy reads and asks it. Neither seam then knows how the other is built: swapping jOOQ never
     * touches authorization, and a new policy input never changes a query's return type.
     */
    @ArchTest
    public static final ArchRule persistenceKnowsNoAuthorization =
            noClasses()
                    .that()
                    .resideInAPackage("..persistence..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage(AUTHZ)
                    .orShould()
                    .dependOnClassesThat()
                    .haveFullyQualifiedName(AUTHORIZER)
                    .because("use cases turn persisted facts into what a policy reads (ADR-0010)")
                    .allowEmptyShould(true);

    /**
     * Request and response shapes live in {@code api.dto}, a sub-package, so they are public; this
     * keeps them where package-private would have: only the HTTP edge (any feature's) uses them.
     */
    @ArchTest
    public static final ArchRule apiDtosStayInTheApi =
            noClasses()
                    .that()
                    .resideOutsideOfPackage("..api..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("..api.dto..")
                    .because("the wire shapes belong to the HTTP edge, not to use cases or domain");

    /**
     * NullAway checks only {@code @NullMarked} code and says nothing about a package that is not,
     * so a new package without its {@code package-info.java} would silently go unchecked.
     */
    @ArchTest
    public static final ArchRule everyPackageIsNullMarked =
            classes()
                    .that()
                    .resideOutsideOfPackage(GENERATED_JOOQ)
                    .should(beInANullMarkedPackage())
                    .because("NullAway skips unmarked code without a warning");

    /**
     * {@code Optional} is a return type, for "may find nothing", never a parameter: not a method's,
     * a constructor's or a record component's. A value that may be absent is a {@code @Nullable}
     * parameter, documented "or null". An {@code Optional} argument makes every caller wrap and
     * every callee unwrap, and still doesn't keep out a null {@code Optional}.
     */
    @ArchTest
    public static final ArchRule noOptionalParameters =
            codeUnits()
                    .that()
                    .areDeclaredInClassesThat()
                    .resideOutsideOfPackage(GENERATED_JOOQ)
                    .should(takeNoOptionalParameter())
                    .because("a value that may be absent is a @Nullable parameter");

    private static ArchCondition<JavaCodeUnit> takeNoOptionalParameter() {
        return new ArchCondition<>("take no Optional parameter") {
            @Override
            public void check(JavaCodeUnit codeUnit, ConditionEvents events) {
                boolean takesOptional =
                        codeUnit.getRawParameterTypes().stream()
                                .anyMatch(type -> type.isEquivalentTo(Optional.class));
                if (takesOptional) {
                    events.add(
                            SimpleConditionEvent.violated(
                                    codeUnit,
                                    codeUnit.getFullName() + " takes an Optional parameter"));
                }
            }
        };
    }

    private static ArchCondition<JavaClass> beInANullMarkedPackage() {
        return new ArchCondition<>("be in a @NullMarked package") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                if (!javaClass.getPackage().isAnnotatedWith(NullMarked.class)) {
                    events.add(
                            SimpleConditionEvent.violated(
                                    javaClass,
                                    javaClass.getPackageName()
                                            + " has no @NullMarked package-info.java ("
                                            + javaClass.getName()
                                            + ")"));
                }
            }
        };
    }

    private ArchitectureRules() {}
}
