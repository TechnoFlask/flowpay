package io.github.technoflask.flowpay.kyc.application.usecase;

import static io.github.technoflask.flowpay.kyc.application.usecase.FixedClock.NOW_MICROS;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.kyc.application.domain.KycStatus;
import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import io.github.technoflask.flowpay.kyc.application.persistence.KycRows;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@Import(FixedClock.class)
class GetCurrentKycApplicationTest {

    @Autowired private GetCurrentKycApplication current;
    @Autowired private SubmitKycApplication submit;
    @Autowired private DSLContext dsl;

    private UUID customer;
    private KycRows rows;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
    }

    @BeforeEach
    void newCustomer() {
        customer = UUID.randomUUID();
        rows = new KycRows(dsl);
    }

    private UUID submitOpen() {
        var result =
                submit.handle(
                        new SubmitKycApplication.Command(
                                customer, "Ananya Verma", LocalDate.of(1990, 4, 12), "ABCPE1234F"));
        return ((SubmitKycApplication.Submitted) result).application().id();
    }

    /** {@code count} rejections, the latest decided at {@code latest}. */
    private UUID reject(int count, Instant latest) {
        UUID id = null;
        for (int i = count - 1; i >= 0; i--) {
            Instant decided = latest.minus(Duration.ofDays(30L * i));
            id =
                    rows.rejected(
                            customer,
                            decided.minusSeconds(60),
                            decided,
                            RejectionReason.IDENTITY_MISMATCH);
        }
        return id;
    }

    @Test
    void isEmptyWithoutAnApplication() {
        assertThat(current.handle(customer)).isEmpty();
    }

    @Test
    void showsTheOpenApplication() {
        UUID id = submitOpen();

        var found = current.handle(customer).orElseThrow();

        assertThat(found.application().id()).isEqualTo(id);
        assertThat(found.application().status()).isEqualTo(KycStatus.SUBMITTED);
        assertThat(found.reviewRequired()).isFalse();
        assertThat(found.canResubmitAt()).isEmpty();
    }

    @Test
    void showsTheMostRecentApplicationNotOnlyTheOpenOne() {
        reject(1, NOW_MICROS.minus(Duration.ofDays(2)));
        UUID open = submitOpen();

        assertThat(current.handle(customer).orElseThrow().application().id()).isEqualTo(open);
    }

    @Test
    void showsWhenARejectedCustomerCanResubmit() {
        Instant decided = NOW_MICROS.minus(Duration.ofMinutes(10));
        UUID id = reject(1, decided);

        var found = current.handle(customer).orElseThrow();

        assertThat(found.application().id()).isEqualTo(id);
        assertThat(found.canResubmitAt()).contains(decided.plus(Duration.ofHours(1)));
        assertThat(found.reviewRequired()).isFalse();
    }

    @Test
    void usesTheConfiguredStepForTheFourthRejection() {
        Instant decided = NOW_MICROS.minus(Duration.ofDays(1));
        reject(4, decided);

        assertThat(current.handle(customer).orElseThrow().canResubmitAt())
                .contains(decided.plus(Duration.ofDays(7)));
    }

    @Test
    void hasNoResubmitTimeOnceTheCooldownIsOver() {
        reject(1, NOW_MICROS.minus(Duration.ofHours(2)));

        assertThat(current.handle(customer).orElseThrow().canResubmitAt()).isEmpty();
    }

    @Test
    void flagsReviewRequiredAfterFiveRejections() {
        reject(5, NOW_MICROS.minus(Duration.ofMinutes(10)));

        var found = current.handle(customer).orElseThrow();

        assertThat(found.reviewRequired()).isTrue();
        assertThat(found.canResubmitAt()).isEmpty();
    }

    @Test
    void showsOnlyTheCallersOwnApplication() {
        submitOpen();

        assertThat(current.handle(UUID.randomUUID())).isEmpty();
    }
}
