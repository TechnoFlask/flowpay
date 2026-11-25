package io.github.technoflask.flowpay.payment;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.junit.ArchTests;
import com.tngtech.archunit.lang.ArchRule;
import io.github.technoflask.flowpay.architecture.ArchitectureRules;

@AnalyzeClasses(
        packagesOf = PaymentServiceApplication.class,
        importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest static final ArchTests common = ArchTests.in(ArchitectureRules.class);

    /**
     * A feature never reads another feature's tables (ADR-0005): only {@code topup} touches the
     * generated {@code top_up} and {@code payment_event} tables, only {@code dispute} the {@code
     * dispute} one, only {@code reconciliation} its {@code reconciliation_*} ones. Others go
     * through the owner's repository, use cases or ports.
     */
    @ArchTest static final ArchRule onlyTopUpReadsTopUpTable = ownTableOnly("topup", "TopUp");

    @ArchTest
    static final ArchRule onlyTopUpReadsPaymentEventTable = ownTableOnly("topup", "PaymentEvent");

    @ArchTest
    static final ArchRule onlyDisputeReadsDisputeTable = ownTableOnly("dispute", "Dispute");

    @ArchTest
    static final ArchRule onlyReconciliationReadsItsTables =
            ownTableOnly("reconciliation", "Reconciliation(Run|Fee|Finding)");

    private static ArchRule ownTableOnly(String feature, String table) {
        return noClasses()
                .that()
                .resideOutsideOfPackages(
                        "io.github.technoflask.flowpay.payment." + feature + "..",
                        "io.github.technoflask.flowpay.payment.jooq..")
                .should()
                .dependOnClassesThat()
                .haveNameMatching(
                        "io\\.github\\.technoflask\\.flowpay\\.payment\\.jooq\\.tables\\.(records\\.)?"
                                + table
                                + "(Record)?")
                .because("only " + feature + " reads its table; others go through it");
    }
}
