package io.github.technoflask.flowpay.wallet.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The rules of {@code ledger_account}'s CHECKs, held in Java. */
class LedgerAccountTest {

    private static final Instant NOW = Instant.parse("2026-11-10T10:00:00Z");
    private static final UUID WALLET = UUID.randomUUID();

    @Test
    void aNewMainBalanceIsEmptyAndBelongsToItsWallet() {
        LedgerAccount main = LedgerAccount.openMainBalance(WALLET, Currency.INR, NOW);

        assertThat(main.id()).isNotNull();
        assertThat(main.kind()).isEqualTo(LedgerAccountKind.MAIN_BALANCE);
        assertThat(main.walletId()).isEqualTo(WALLET);
        assertThat(main.currency()).isEqualTo(Currency.INR);
        assertThat(main.balance()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(main.createdAt()).isEqualTo(NOW);
    }

    @Test
    void eachMainBalanceHasItsOwnId() {
        assertThat(LedgerAccount.openMainBalance(WALLET, Currency.INR, NOW).id())
                .isNotEqualTo(LedgerAccount.openMainBalance(WALLET, Currency.INR, NOW).id());
    }

    @Test
    void aMainBalanceNeedsAWallet() {
        assertThatNullPointerException()
                .isThrownBy(() -> LedgerAccount.openMainBalance(null, Currency.INR, NOW));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> account(LedgerAccountKind.MAIN_BALANCE, null, "0"));
    }

    @Test
    void aSystemAccountHasNoWallet() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> account(LedgerAccountKind.FUNDING_CLEARING, WALLET, "0"));
        assertThat(account(LedgerAccountKind.FUNDING_CLEARING, null, "0").walletId()).isNull();
    }

    @Test
    void aCustomerAccountNeverGoesNegative() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> account(LedgerAccountKind.MAIN_BALANCE, WALLET, "-0.01"));
    }

    @Test
    void aSystemAccountMayGoNegative() {
        assertThat(account(LedgerAccountKind.FUNDING_CLEARING, null, "-500.00").balance())
                .isEqualByComparingTo("-500.00");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.001", "10.555"})
    void refusesMoreDecimalsThanTheCurrencyHas(String balance) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> account(LedgerAccountKind.MAIN_BALANCE, WALLET, balance));
    }

    /** Trailing zeros are not decimals: Postgres may hand back {@code 10.500}. */
    @ParameterizedTest
    @ValueSource(strings = {"10", "10.5", "10.50", "10.500", "0"})
    void acceptsAmountsThatFitTheCurrency(String balance) {
        assertThat(account(LedgerAccountKind.MAIN_BALANCE, WALLET, balance).balance())
                .isEqualByComparingTo(balance);
    }

    private static LedgerAccount account(LedgerAccountKind kind, UUID walletId, String balance) {
        return new LedgerAccount(
                UUID.randomUUID(), kind, walletId, Currency.INR, new BigDecimal(balance), NOW);
    }
}
