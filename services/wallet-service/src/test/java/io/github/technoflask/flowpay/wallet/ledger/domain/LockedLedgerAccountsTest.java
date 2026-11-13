package io.github.technoflask.flowpay.wallet.ledger.domain;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * What a Wallet holds is the sum of all its locked Customer Ledger Accounts, whichever kind each
 * is: the Balance Cap counts them all, so M3's Pots need no change to it. M2's schema allows one
 * Customer account per Wallet, so a second one can only be shown here, in the domain.
 */
class LockedLedgerAccountsTest {

    private static final Instant NOW = Instant.parse("2026-11-13T10:00:00Z");

    @Test
    void heldIsTheSumOfEveryLockedAccountOfTheWallet() {
        UUID wallet = UUID.randomUUID();
        LockedLedgerAccounts locked =
                new LockedLedgerAccounts(
                        List.of(
                                customer(wallet, "150000"),
                                customer(wallet, "40000"),
                                customer(UUID.randomUUID(), "999"),
                                system("-5000")));

        assertThat(locked.heldBy(wallet, Currency.INR)).isEqualTo(inr("190000.00"));
    }

    @Test
    void aWalletWithNothingLockedHoldsZero() {
        LockedLedgerAccounts locked = new LockedLedgerAccounts(List.of(system("-5000")));

        assertThat(locked.heldBy(UUID.randomUUID(), Currency.INR)).isEqualTo(inr("0"));
    }

    /**
     * A second Customer account of the same Wallet, as M3's Pot will be. Same kind as the Main
     * Balance only because M2 has no other Customer kind; the sum never looks at the kind.
     */
    private static LedgerAccount customer(UUID wallet, String balance) {
        return new LedgerAccount(
                UUID.randomUUID(), LedgerAccountKind.MAIN_BALANCE, wallet, money(balance), NOW);
    }

    private static LedgerAccount system(String balance) {
        return new LedgerAccount(
                UUID.randomUUID(), LedgerAccountKind.FUNDING_CLEARING, null, money(balance), NOW);
    }

    private static Money money(String amount) {
        return inr(amount);
    }
}
