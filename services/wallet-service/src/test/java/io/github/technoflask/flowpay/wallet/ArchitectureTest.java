package io.github.technoflask.flowpay.wallet;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.properties.HasName;
import com.tngtech.archunit.core.domain.properties.HasOwner;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.junit.ArchTests;
import com.tngtech.archunit.lang.ArchRule;
import io.github.technoflask.flowpay.architecture.ArchitectureRules;

@AnalyzeClasses(
        packagesOf = WalletServiceApplication.class,
        importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest static final ArchTests common = ArchTests.in(ArchitectureRules.class);

    /**
     * ADR-0005, ADR-0006: the ledger posts Journal Entries and never learns what a Wallet, a
     * Funding or a Transfer is. The dependency runs from them to the ledger, never back.
     */
    @ArchTest
    static final ArchRule ledgerKnowsNoBusinessFeature =
            noClasses()
                    .that()
                    .resideInAPackage("io.github.technoflask.flowpay.wallet.ledger..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(
                            "io.github.technoflask.flowpay.wallet.wallet..",
                            "io.github.technoflask.flowpay.wallet.funding..",
                            "io.github.technoflask.flowpay.wallet.transfer..",
                            "io.github.technoflask.flowpay.wallet.limit..",
                            "io.github.technoflask.flowpay.wallet.activity..",
                            "io.github.technoflask.flowpay.wallet.dispute..")
                    .because("the ledger is independent of the features that use it (ADR-0006)");

    /**
     * Limits are policy every money feature consults: Wallet, Funding and Transfer depend on them,
     * never the reverse, so the Limit code can't grow a cycle back into a feature.
     */
    @ArchTest
    static final ArchRule limitsKnowNoMoneyFeature =
            noClasses()
                    .that()
                    .resideInAPackage("io.github.technoflask.flowpay.wallet.limit..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(
                            "io.github.technoflask.flowpay.wallet.wallet..",
                            "io.github.technoflask.flowpay.wallet.funding..",
                            "io.github.technoflask.flowpay.wallet.transfer..",
                            "io.github.technoflask.flowpay.wallet.activity..",
                            "io.github.technoflask.flowpay.wallet.dispute..")
                    .because("features depend on their Limits, not the other way round");

    /**
     * Activity reads money movements only through its {@code ActivitySource} port, which each
     * feature implements: it never sees their tables, statuses or decline rules. It may use {@code
     * wallet} (to find the caller's Wallet, and its {@code Handle}, {@code MoneyResponse} and
     * not-provisioned problem), as every money feature does. A denylist: a new money feature is
     * added here.
     */
    @ArchTest
    static final ArchRule activityKnowsNoMoneyFeature =
            noClasses()
                    .that()
                    .resideInAPackage("io.github.technoflask.flowpay.wallet.activity..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(
                            "io.github.technoflask.flowpay.wallet.funding..",
                            "io.github.technoflask.flowpay.wallet.transfer..",
                            "io.github.technoflask.flowpay.wallet.dispute..",
                            "io.github.technoflask.flowpay.wallet.ledger..",
                            "io.github.technoflask.flowpay.wallet.limit..",
                            "io.github.technoflask.flowpay.wallet.jooq..")
                    .because("movements reach Activity through the port their owners implement");

    /**
     * A feature never reads another feature's tables (ADR-0005): only {@code transfer} touches the
     * generated {@code transfer} table and record, only {@code funding} the {@code funding} ones.
     * Others reach them through a port the owner implements ({@code WindowTotals}, {@code
     * ActivitySource}).
     */
    @ArchTest
    static final ArchRule onlyTransferReadsTransferTable = ownTableOnly("transfer", "Transfer");

    @ArchTest
    static final ArchRule onlyFundingReadsFundingTable = ownTableOnly("funding", "Funding");

    @ArchTest
    static final ArchRule onlyDisputeReadsDisputeHoldTable = ownTableOnly("dispute", "DisputeHold");

    private static ArchRule ownTableOnly(String feature, String table) {
        return noClasses()
                .that()
                .resideOutsideOfPackages(
                        "io.github.technoflask.flowpay.wallet." + feature + "..",
                        "io.github.technoflask.flowpay.wallet.jooq..")
                .should()
                .dependOnClassesThat()
                .haveNameMatching(
                        "io\\.github\\.technoflask\\.flowpay\\.wallet\\.jooq\\.tables\\.(records\\.)?"
                                + table
                                + "(Record)?")
                .because("only " + feature + " reads its table; others go through its port");
    }

    /** The feature packages depend on each other in one direction only. */
    @ArchTest
    static final ArchRule featuresAreFreeOfCycles =
            slices().matching("io.github.technoflask.flowpay.wallet.(*)..")
                    .should()
                    .beFreeOfCycles();

    /**
     * Locked accounts are only ever what {@code Ledger.lock} read under {@code FOR UPDATE}; a
     * snapshot built anywhere else would let a business check run against unlocked balances.
     */
    @ArchTest
    static final ArchRule onlyTheLedgerBuildsLockedAccounts =
            noClasses()
                    .that()
                    .doNotHaveFullyQualifiedName(
                            "io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger")
                    .should()
                    .callConstructorWhere(
                            JavaCall.Predicates.target(
                                    HasOwner.Predicates.With.owner(
                                            HasName.Predicates.name(
                                                    "io.github.technoflask.flowpay.wallet.ledger"
                                                            + ".domain.LockedLedgerAccounts"))))
                    .because("only the Ledger's lock produces locked accounts (ADR-0006)");
}
