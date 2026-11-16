package io.github.technoflask.flowpay.wallet.ledger.domain;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.github.technoflask.flowpay.money.Currency;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * What a Wallet holds is the sum of all its locked Customer Ledger Accounts, whichever kind each
 * is, so M3's Pots need no change to it; and it is only answered for a Wallet locked whole. M2's
 * schema allows one Customer account per Wallet, so a second one can only be shown here.
 */
class LockedLedgerAccountsTest {

    private static final Instant NOW = Instant.parse("2026-11-13T10:00:00Z");

    @Test
    void heldIsTheSumOfEveryLockedAccountOfAWholeWallet() {
        UUID wallet = UUID.randomUUID();
        LockedLedgerAccounts locked =
                new LockedLedgerAccounts(
                        List.of(
                                customer(wallet, "150000"),
                                customer(wallet, "40000"),
                                customer(UUID.randomUUID(), "999"),
                                system("-5000")),
                        Set.of(wallet));

        assertThat(locked.heldBy(wallet, Currency.INR)).isEqualTo(inr("190000.00"));
    }

    /** A sum over some of a Wallet's accounts would be too low, so a check would pass wrongly. */
    @Test
    void refusesToSayWhatAWalletNotLockedWholeHolds() {
        UUID wallet = UUID.randomUUID();
        LockedLedgerAccounts locked =
                new LockedLedgerAccounts(List.of(customer(wallet, "100"), system("-100")));

        assertThatIllegalStateException().isThrownBy(() -> locked.heldBy(wallet, Currency.INR));
    }

    @Test
    void findsAWalletsLockedMainBalance() {
        UUID wallet = UUID.randomUUID();
        LedgerAccount main = customer(wallet, "100");
        LockedLedgerAccounts locked = new LockedLedgerAccounts(List.of(system("-100"), main));

        assertThat(locked.mainBalanceOf(wallet)).isEqualTo(main);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> locked.mainBalanceOf(UUID.randomUUID()));
    }

    /**
     * A Customer account of the Wallet. The second one in a test stands for M3's Pot; it has the
     * Main Balance's kind only because M2 has no other Customer kind, and the sum never looks at
     * the kind.
     */
    private static LedgerAccount customer(UUID wallet, String balance) {
        return new LedgerAccount(
                UUID.randomUUID(), LedgerAccountKind.MAIN_BALANCE, wallet, inr(balance), NOW);
    }

    private static LedgerAccount system(String balance) {
        return new LedgerAccount(
                UUID.randomUUID(), LedgerAccountKind.FUNDING_CLEARING, null, inr(balance), NOW);
    }
}
