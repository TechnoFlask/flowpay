package io.github.technoflask.flowpay.wallet;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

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
     * ADR-0005, ADR-0006, S-11.3: the ledger posts Journal Entries and never learns what a Wallet,
     * a Funding or a Transfer is. The dependency runs from them to the ledger, never back.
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
                            "io.github.technoflask.flowpay.wallet.transfer..")
                    .because("the ledger is independent of the features that use it (ADR-0006)");
}
