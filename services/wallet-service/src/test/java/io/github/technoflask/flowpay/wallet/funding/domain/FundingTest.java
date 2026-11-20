package io.github.technoflask.flowpay.wallet.funding.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The lifecycle and the rules of {@code funding}'s CHECKs, held in Java. */
class FundingTest {

    private static final Instant OPENED = Instant.parse("2026-11-20T10:00:00Z");
    private static final Instant SETTLED = Instant.parse("2026-11-20T10:05:00Z");
    private static final UUID TOP_UP = UUID.randomUUID();
    private static final UUID WALLET = UUID.randomUUID();
    private static final UUID ENTRY = UUID.randomUUID();

    @Test
    void aPendingFundingIsKeyedByItsTopUpAndHasNoOutcomeYet() {
        Funding funding = pending();

        assertThat(funding.id()).isEqualTo(TOP_UP);
        assertThat(funding.status()).isEqualTo(FundingStatus.PENDING);
        assertThat(funding.isPending()).isTrue();
        assertThat(funding.journalEntryId()).isNull();
        assertThat(funding.declineReason()).isNull();
        assertThat(funding.limitValue()).isNull();
        assertThat(funding.createdAt()).isEqualTo(OPENED);
        assertThat(funding.settledAt()).isNull();
    }

    @Test
    void completingKeepsTheFundingAndAddsItsJournalEntry() {
        Funding completed = pending().complete(ENTRY, SETTLED);

        assertThat(completed.id()).isEqualTo(TOP_UP);
        assertThat(completed.status()).isEqualTo(FundingStatus.COMPLETED);
        assertThat(completed.journalEntryId()).isEqualTo(ENTRY);
        assertThat(completed.declineReason()).isNull();
        assertThat(completed.amount()).isEqualTo(inr("500"));
        assertThat(completed.createdAt()).isEqualTo(OPENED);
        assertThat(completed.settledAt()).isEqualTo(SETTLED);
    }

    @Test
    void decliningAfterOpeningRecordsTheReasonAndNoJournalEntry() {
        Funding declined = pending().decline(FundingDeclineReason.WALLET_NOT_OPEN, null, SETTLED);

        assertThat(declined.status()).isEqualTo(FundingStatus.DECLINED);
        assertThat(declined.declineReason()).isEqualTo(FundingDeclineReason.WALLET_NOT_OPEN);
        assertThat(declined.journalEntryId()).isNull();
        assertThat(declined.settledAt()).isEqualTo(SETTLED);
    }

    @Test
    void cancellingRecordsNeitherAReasonNorAJournalEntry() {
        Funding cancelled = pending().cancel(SETTLED);

        assertThat(cancelled.status()).isEqualTo(FundingStatus.CANCELLED);
        assertThat(cancelled.declineReason()).isNull();
        assertThat(cancelled.journalEntryId()).isNull();
        assertThat(cancelled.settledAt()).isEqualTo(SETTLED);
    }

    @Test
    void aFundingDeclinedAtOpeningIsSettledWhenItIsCreated() {
        Funding declined =
                Funding.declinedAtOpening(
                        TOP_UP,
                        WALLET,
                        inr("60000"),
                        FundingDeclineReason.WALLET_FUNDING_MAXIMUM_EXCEEDED,
                        inr("50000"),
                        OPENED);

        assertThat(declined.status()).isEqualTo(FundingStatus.DECLINED);
        assertThat(declined.limitValue()).isEqualTo(inr("50000"));
        assertThat(declined.settledAt()).isEqualTo(OPENED);
    }

    /** It settles once: every transition needs a Pending Funding. */
    @Test
    void aSettledFundingHasNoTransitions() {
        Funding completed = pending().complete(ENTRY, SETTLED);
        Funding cancelled = pending().cancel(SETTLED);

        assertThatIllegalStateException().isThrownBy(() -> completed.cancel(SETTLED));
        assertThatIllegalStateException()
                .isThrownBy(
                        () ->
                                completed.decline(
                                        FundingDeclineReason.WALLET_NOT_OPEN, null, SETTLED));
        assertThatIllegalStateException().isThrownBy(() -> cancelled.complete(ENTRY, SETTLED));
        assertThatIllegalStateException().isThrownBy(() -> cancelled.cancel(SETTLED));
    }

    @Test
    void everyLimitDeclineCarriesTheLimitsValueAndNothingElseDoes() {
        for (FundingDeclineReason limit :
                new FundingDeclineReason[] {
                    FundingDeclineReason.WALLET_FUNDING_MAXIMUM_EXCEEDED,
                    FundingDeclineReason.WALLET_FUNDING_LIMIT_EXCEEDED,
                    FundingDeclineReason.WALLET_BALANCE_CAP_EXCEEDED
                }) {
            assertThat(pending().decline(limit, inr("100000"), SETTLED).limitValue())
                    .isEqualTo(inr("100000"));
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> pending().decline(limit, null, SETTLED));
        }
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                pending()
                                        .decline(
                                                FundingDeclineReason.WALLET_NOT_OPEN,
                                                inr("100000"),
                                                SETTLED));
    }

    @Test
    void theAmountIsPositive() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> Funding.pending(TOP_UP, WALLET, inr("0"), OPENED));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> Funding.pending(TOP_UP, WALLET, inr("-1"), OPENED));
    }

    @Test
    void theOutcomeMatchesTheStatus() {
        // Completed with a reason.
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                funding(
                                        FundingStatus.COMPLETED,
                                        FundingDeclineReason.WALLET_NOT_OPEN,
                                        ENTRY,
                                        SETTLED));
        // Declined without a reason.
        assertThatIllegalArgumentException()
                .isThrownBy(() -> funding(FundingStatus.DECLINED, null, null, SETTLED));
        // Pending or Cancelled with a Journal Entry.
        assertThatIllegalArgumentException()
                .isThrownBy(() -> funding(FundingStatus.PENDING, null, ENTRY, null));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> funding(FundingStatus.CANCELLED, null, ENTRY, SETTLED));
        assertThatNullPointerException().isThrownBy(() -> pending().complete(null, SETTLED));
    }

    @Test
    void onlyAPendingFundingLacksASettledTime() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> funding(FundingStatus.PENDING, null, null, SETTLED));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> funding(FundingStatus.CANCELLED, null, null, null));
    }

    private static Funding pending() {
        return Funding.pending(TOP_UP, WALLET, inr("500"), OPENED);
    }

    private static Funding funding(
            FundingStatus status,
            FundingDeclineReason reason,
            UUID journalEntryId,
            Instant settledAt) {
        return new Funding(
                TOP_UP,
                WALLET,
                inr("500"),
                status,
                reason,
                null,
                journalEntryId,
                OPENED,
                settledAt);
    }

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }
}
