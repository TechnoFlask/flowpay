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
 * is, and it is only answered for a Wallet locked whole. Every account is in the movement's
 * currency.
 */
class LockedLedgerAccountsTest {

    private static final Instant NOW = Instant.parse("2026-11-13T10:00:00Z");

    @Test
    void heldIsTheSumOfEveryLockedAccountOfAWholeWallet() {
        UUID wallet = UUID.randomUUID();
        LockedLedgerAccounts locked =
                new LockedLedgerAccounts(
                        List.of(
                                customer(wallet, LedgerAccountKind.MAIN_BALANCE, "150000"),
                                customer(wallet, LedgerAccountKind.DISPUTED, "40000"),
                                customer(UUID.randomUUID(), LedgerAccountKind.MAIN_BALANCE, "999"),
                                system("-5000")),
                        Set.of(wallet),
                        Currency.INR);

        assertThat(locked.heldBy(wallet)).isEqualTo(inr("190000.00"));
    }

    /** A sum over some of a Wallet's accounts would be too low, so a check would pass wrongly. */
    @Test
    void refusesToSayWhatAWalletNotLockedWholeHolds() {
        UUID wallet = UUID.randomUUID();
        LockedLedgerAccounts locked =
                new LockedLedgerAccounts(
                        List.of(main(wallet, "100"), system("-100")), Set.of(), Currency.INR);

        assertThatIllegalStateException().isThrownBy(() -> locked.heldBy(wallet));
    }

    @Test
    void findsAWalletsLockedMainBalance() {
        UUID wallet = UUID.randomUUID();
        LedgerAccount main = main(wallet, "100");
        LockedLedgerAccounts locked =
                new LockedLedgerAccounts(List.of(system("-100"), main), Set.of(), Currency.INR);

        assertThat(locked.mainBalanceOf(wallet)).isEqualTo(main);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> locked.mainBalanceOf(UUID.randomUUID()));
    }

    @Test
    void refusesTheSameAccountTwice() {
        LedgerAccount main = main(UUID.randomUUID(), "100");

        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                new LockedLedgerAccounts(
                                        List.of(main, main), Set.of(), Currency.INR));
    }

    private static LedgerAccount main(UUID wallet, String balance) {
        return customer(wallet, LedgerAccountKind.MAIN_BALANCE, balance);
    }

    private static LedgerAccount customer(UUID wallet, LedgerAccountKind kind, String balance) {
        return new LedgerAccount(UUID.randomUUID(), kind, wallet, inr(balance), NOW);
    }

    private static LedgerAccount system(String balance) {
        return new LedgerAccount(
                UUID.randomUUID(), LedgerAccountKind.FUNDING_CLEARING, null, inr(balance), NOW);
    }
}
