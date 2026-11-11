package io.github.technoflask.flowpay.wallet.funding.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import io.github.technoflask.flowpay.wallet.ledger.domain.Currency;
import io.github.technoflask.flowpay.wallet.ledger.domain.Money;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The rules of {@code funding}'s CHECKs, held in Java. */
class FundingTest {

    private static final Instant NOW = Instant.parse("2026-11-11T10:00:00Z");
    private static final UUID WALLET = UUID.randomUUID();
    private static final UUID ENTRY = UUID.randomUUID();

    @Test
    void aCompletedFundingHasItsJournalEntryAndNoReason() {
        Funding funding = Funding.completed(WALLET, inr("500"), ENTRY, NOW);

        assertThat(funding.id()).isNotNull();
        assertThat(funding.status()).isEqualTo(FundingStatus.COMPLETED);
        assertThat(funding.journalEntryId()).isEqualTo(ENTRY);
        assertThat(funding.declineReason()).isNull();
        assertThat(funding.limitValue()).isNull();
        assertThat(funding.amount()).isEqualTo(inr("500"));
        assertThat(funding.createdAt()).isEqualTo(NOW);
    }

    @Test
    void aDeclinedFundingHasItsReasonAndNoJournalEntry() {
        Funding funding =
                Funding.declined(
                        WALLET, inr("500"), FundingDeclineReason.WALLET_NOT_OPEN, null, NOW);

        assertThat(funding.status()).isEqualTo(FundingStatus.DECLINED);
        assertThat(funding.declineReason()).isEqualTo(FundingDeclineReason.WALLET_NOT_OPEN);
        assertThat(funding.journalEntryId()).isNull();
    }

    @Test
    void onlyABalanceCapDeclineCarriesTheLimitsValue() {
        assertThat(
                        Funding.declined(
                                        WALLET,
                                        inr("500"),
                                        FundingDeclineReason.BALANCE_CAP_EXCEEDED,
                                        inr("200000"),
                                        NOW)
                                .limitValue())
                .isEqualTo(inr("200000"));
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                Funding.declined(
                                        WALLET,
                                        inr("500"),
                                        FundingDeclineReason.BALANCE_CAP_EXCEEDED,
                                        null,
                                        NOW));
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                Funding.declined(
                                        WALLET,
                                        inr("500"),
                                        FundingDeclineReason.WALLET_NOT_OPEN,
                                        inr("200000"),
                                        NOW));
    }

    @Test
    void theAmountIsPositive() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> Funding.completed(WALLET, inr("0"), ENTRY, NOW));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> Funding.completed(WALLET, inr("-1"), ENTRY, NOW));
    }

    @Test
    void theOutcomeIsConsistent() {
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                new Funding(
                                        UUID.randomUUID(),
                                        WALLET,
                                        inr("1"),
                                        FundingStatus.COMPLETED,
                                        FundingDeclineReason.WALLET_NOT_OPEN,
                                        null,
                                        ENTRY,
                                        NOW));
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                new Funding(
                                        UUID.randomUUID(),
                                        WALLET,
                                        inr("1"),
                                        FundingStatus.DECLINED,
                                        null,
                                        null,
                                        null,
                                        NOW));
        assertThatNullPointerException()
                .isThrownBy(() -> Funding.completed(WALLET, inr("1"), null, NOW));
    }

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }
}
