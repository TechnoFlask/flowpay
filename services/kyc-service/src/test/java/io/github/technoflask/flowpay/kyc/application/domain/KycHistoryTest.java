package io.github.technoflask.flowpay.kyc.application.domain;

import static io.github.technoflask.flowpay.kyc.application.domain.KycStatus.REJECTED;
import static io.github.technoflask.flowpay.kyc.application.domain.KycStatus.SUBMITTED;
import static io.github.technoflask.flowpay.kyc.application.domain.KycStatus.VERIFIED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck.Allowed;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck.AlreadyVerified;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck.ApplicationOpen;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck.Cooldown;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck.ReviewRequired;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class KycHistoryTest {

    private static final UUID CUSTOMER = UUID.fromString("0f5a6c1e-8a43-4b8e-9d4c-2f9a5e7b1c3d");
    private static final Instant NOW = Instant.parse("2026-11-09T06:00:00Z");

    /** The confirmed defaults (D1). */
    private static final SubmissionRules RULES =
            new SubmissionRules(
                    5,
                    new CooldownSchedule(
                            List.of(
                                    Duration.ofHours(1),
                                    Duration.ofHours(24),
                                    Duration.ofHours(72),
                                    Duration.ofDays(7))));

    @Test
    void aFirstApplicationIsAllowed() {
        assertThat(history().checkSubmission(NOW, RULES)).isEqualTo(new Allowed());
    }

    @Test
    void aVerifiedCustomerIsRefused() {
        assertThat(history(verified(days(30))).checkSubmission(NOW, RULES))
                .isEqualTo(new AlreadyVerified());
    }

    @Test
    void anOpenApplicationIsRefused() {
        assertThat(history(submitted(minutes(5))).checkSubmission(NOW, RULES))
                .isEqualTo(new ApplicationOpen());
    }

    @Test
    void theCooldownRunsFromTheRejection() {
        Instant decided = NOW.minus(minutes(20));

        assertThat(history(rejected(decided)).checkSubmission(NOW, RULES))
                .isEqualTo(new Cooldown(decided.plus(Duration.ofHours(1))));
    }

    @Test
    void theCooldownEndsExactlyOnTime() {
        Instant decided = NOW.minus(Duration.ofHours(1));

        assertThat(history(rejected(decided)).checkSubmission(NOW, RULES)).isEqualTo(new Allowed());
    }

    @Test
    void theCooldownGrowsWithEachRejection() {
        Instant latest = NOW.minus(Duration.ofHours(30));
        KycHistory history = history(rejected(days(10)), rejected(days(5)), rejected(latest));

        assertThat(history.checkSubmission(NOW, RULES))
                .isEqualTo(new Cooldown(latest.plus(Duration.ofHours(72))));
    }

    /** By decision time, not by list order: the repository's order is not relied on. */
    @Test
    void theCooldownRunsFromTheLatestRejection() {
        Instant latest = NOW.minus(minutes(10));
        KycHistory history = history(rejected(latest), rejected(days(3)));

        assertThat(history.checkSubmission(NOW, RULES))
                .isEqualTo(new Cooldown(latest.plus(Duration.ofHours(24))));
    }

    @Test
    void theFifthRejectionMeansReviewRequired() {
        assertThat(rejections(5).checkSubmission(NOW, RULES)).isEqualTo(new ReviewRequired());
    }

    @Test
    void fourRejectionsAreStillACooldown() {
        assertThat(rejections(4).checkSubmission(NOW, RULES)).isInstanceOf(Cooldown.class);
    }

    @Test
    void reviewRequiredOutlastsTheCooldown() {
        KycHistory history = rejections(5);

        assertThat(history.checkSubmission(NOW.plus(Duration.ofDays(365)), RULES))
                .isEqualTo(new ReviewRequired());
    }

    @Test
    void countsOnlyRejections() {
        KycHistory history =
                history(
                        rejected(days(3)),
                        rejected(days(2)),
                        verified(days(1)),
                        submitted(days(0)));

        assertThat(history.rejectionCount()).isEqualTo(2);
    }

    /** The rejection that brings the count to the cap publishes KycReviewRequired, once. */
    @Test
    void theFifthRejectionReachesTheCap() {
        assertThat(rejections(4).reachedReviewCap(RULES)).isFalse();
        assertThat(rejections(5).reachedReviewCap(RULES)).isTrue();
    }

    /**
     * Review Required refuses new submissions, so the count can't pass the cap in M1. If it ever
     * did (say the cap was lowered), the event must not fire a second time.
     */
    @Test
    void passingTheCapDoesNotReachItAgain() {
        assertThat(rejections(6).reachedReviewCap(RULES)).isFalse();
    }

    /** D1's order: Already verified, Review required, Application open, Cooldown. */
    @Test
    void verifiedComesFirst() {
        List<KycApplication> applications = new ArrayList<>(rejectionList(5));
        applications.add(verified(minutes(1)));

        assertThat(new KycHistory(applications).checkSubmission(NOW, RULES))
                .isEqualTo(new AlreadyVerified());
    }

    @Test
    void reviewRequiredComesBeforeAnOpenApplication() {
        List<KycApplication> applications = new ArrayList<>(rejectionList(5));
        applications.add(submitted(minutes(1)));

        assertThat(new KycHistory(applications).checkSubmission(NOW, RULES))
                .isEqualTo(new ReviewRequired());
    }

    @Test
    void anOpenApplicationComesBeforeTheCooldown() {
        KycHistory history = history(rejected(minutes(30)), submitted(minutes(1)));

        assertThat(history.checkSubmission(NOW, RULES)).isEqualTo(new ApplicationOpen());
    }

    @Test
    void theLatestIsTheLastSubmittedWhateverTheOrder() {
        KycApplication older = rejected(days(2));
        KycApplication newest = submitted(minutes(5));

        assertThat(history(newest, older).latest()).contains(newest);
        assertThat(history(older, newest).latest()).contains(newest);
        assertThat(history().latest()).isEmpty();
    }

    @Test
    void historyIsOneCustomers() {
        KycApplication other =
                KycApplication.restore(
                        UUID.randomUUID(), UUID.randomUUID(), SUBMITTED, null, NOW, null);

        assertThatThrownBy(() -> new KycHistory(List.of(submitted(minutes(1)), other)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rulesNeedAPositiveCap() {
        CooldownSchedule schedule = RULES.cooldowns();

        assertThatThrownBy(() -> new SubmissionRules(0, schedule))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static KycHistory history(KycApplication... applications) {
        return new KycHistory(List.of(applications));
    }

    private static KycHistory rejections(int count) {
        return new KycHistory(rejectionList(count));
    }

    /** One a day, the latest a minute ago. */
    private static List<KycApplication> rejectionList(int count) {
        List<KycApplication> applications = new ArrayList<>();
        for (int i = count - 1; i >= 0; i--) {
            applications.add(rejected(NOW.minus(Duration.ofDays(i)).minus(minutes(1))));
        }
        return applications;
    }

    private static KycApplication submitted(Duration ago) {
        return KycApplication.restore(
                UUID.randomUUID(), CUSTOMER, SUBMITTED, null, NOW.minus(ago), null);
    }

    private static KycApplication verified(Duration ago) {
        Instant decided = NOW.minus(ago);
        return KycApplication.restore(
                UUID.randomUUID(), CUSTOMER, VERIFIED, null, decided.minus(minutes(1)), decided);
    }

    private static KycApplication rejected(Duration ago) {
        return rejected(NOW.minus(ago));
    }

    private static KycApplication rejected(Instant decided) {
        return KycApplication.restore(
                UUID.randomUUID(),
                CUSTOMER,
                REJECTED,
                RejectionReason.IDENTITY_MISMATCH,
                decided.minus(minutes(1)),
                decided);
    }

    private static Duration minutes(long minutes) {
        return Duration.ofMinutes(minutes);
    }

    private static Duration days(long days) {
        return Duration.ofDays(days);
    }
}
