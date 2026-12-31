package io.github.technoflask.flowpay.wallet;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaClass;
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
                            "io.github.technoflask.flowpay.wallet.dispute..",
                            "io.github.technoflask.flowpay.wallet.contact..")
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
                            "io.github.technoflask.flowpay.wallet.dispute..",
                            "io.github.technoflask.flowpay.wallet.contact..")
                    .because("features depend on their Limits, not the other way round");

    /**
     * Activity reads money movements only through its {@code ActivitySource} port, which each
     * feature implements in its {@code protocol}: it never sees their tables, statuses or decline
     * rules. It may use {@code wallet} (to find the caller's Wallet, and its {@code Handle}), as
     * every money feature does. A denylist: a new money feature is added here.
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
                            "io.github.technoflask.flowpay.wallet.contact..",
                            "io.github.technoflask.flowpay.wallet.ledger..",
                            "io.github.technoflask.flowpay.wallet.limit..",
                            "io.github.technoflask.flowpay.wallet.jooq..")
                    .because("movements reach Activity through the port their owners implement");

    /**
     * A feature's {@code persistence} is its own (ADR-0005): another feature reaches its data only
     * through what it offers in its {@code protocol} ({@code FindWallet}, {@code PostToLedger},
     * {@code WindowTotals}, an {@code ActivitySource}), never its repositories or queries.
     */
    @ArchTest static final ArchRule onlyActivityUsesItsPersistence = ownPersistenceOnly("activity");

    @ArchTest static final ArchRule onlyContactUsesItsPersistence = ownPersistenceOnly("contact");
    @ArchTest static final ArchRule onlyDisputeUsesItsPersistence = ownPersistenceOnly("dispute");

    @ArchTest static final ArchRule onlyFundingUsesItsPersistence = ownPersistenceOnly("funding");

    @ArchTest static final ArchRule onlyLedgerUsesItsPersistence = ownPersistenceOnly("ledger");

    @ArchTest static final ArchRule onlyLimitUsesItsPersistence = ownPersistenceOnly("limit");

    @ArchTest static final ArchRule onlyTransferUsesItsPersistence = ownPersistenceOnly("transfer");

    @ArchTest static final ArchRule onlyWalletUsesItsPersistence = ownPersistenceOnly("wallet");

    private static ArchRule ownPersistenceOnly(String feature) {
        String home = "io.github.technoflask.flowpay.wallet." + feature;
        return noClasses()
                .that()
                .resideOutsideOfPackage(home + "..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage(home + ".persistence..")
                .allowEmptyShould(true)
                .because(
                        "only "
                                + feature
                                + " uses its persistence; others go through its protocol");
    }

    /**
     * The {@code wallet} and {@code handle} tables are the wallet feature's: every other feature
     * finds a Wallet through {@code FindWallet}, never by reading them, even outside a {@code
     * persistence} package.
     */
    @ArchTest static final ArchRule onlyWalletReadsWalletTable = ownTableOnly("wallet", "Wallet");

    @ArchTest static final ArchRule onlyWalletReadsHandleTable = ownTableOnly("wallet", "Handle");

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

    /**
     * The feature packages depend on each other in one direction only. The generated jOOQ classes
     * are left out: they name the features' enums and value types (the converters), so every
     * feature that reads a table would close a loop through them.
     */
    @ArchTest
    static final ArchRule featuresAreFreeOfCycles =
            slices().matching("io.github.technoflask.flowpay.wallet.(*)..")
                    .should()
                    .beFreeOfCycles()
                    .ignoreDependency(
                            JavaClass.Predicates.resideInAPackage(
                                    "io.github.technoflask.flowpay.wallet.jooq.."),
                            DescribedPredicate.alwaysTrue());

    /**
     * Locked accounts are only ever what {@code PostToLedger}'s lock read under {@code FOR UPDATE};
     * a snapshot built anywhere else would let a business check run against unlocked balances.
     */
    @ArchTest
    static final ArchRule onlyTheLedgerBuildsLockedAccounts =
            noClasses()
                    .that()
                    .doNotHaveFullyQualifiedName(
                            "io.github.technoflask.flowpay.wallet.ledger.protocol.PostToLedger")
                    .should()
                    .callConstructorWhere(
                            JavaCall.Predicates.target(
                                    HasOwner.Predicates.With.owner(
                                            HasName.Predicates.name(
                                                    "io.github.technoflask.flowpay.wallet.ledger"
                                                            + ".domain.LockedLedgerAccounts"))))
                    .because("only the Ledger's lock produces locked accounts (ADR-0006)");
}
