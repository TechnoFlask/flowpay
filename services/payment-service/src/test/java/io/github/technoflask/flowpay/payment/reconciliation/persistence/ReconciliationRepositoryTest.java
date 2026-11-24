package io.github.technoflask.flowpay.payment.reconciliation.persistence;

import static io.github.technoflask.flowpay.payment.jooq.tables.ReconciliationFinding.RECONCILIATION_FINDING;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.payment.reconciliation.domain.Finding;
import io.github.technoflask.flowpay.payment.reconciliation.domain.FindingKind;
import io.github.technoflask.flowpay.payment.reconciliation.domain.FindingStatus;
import io.github.technoflask.flowpay.payment.reconciliation.domain.Look;
import io.github.technoflask.flowpay.payment.reconciliation.domain.StoredFinding;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * {@code reconciliation_*} against the payment database (S-24.6): a finding is one row however
 * often it is found; CLEARED comes back OPEN if found again; a human's RESOLVED stays.
 */
@SpringBootTest
class ReconciliationRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-02-01T00:00:00Z");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
    }

    @Autowired private ReconciliationRepository repository;

    @Test
    void theSameFindingTwiceIsOneRowSaidByTheLatestRun() {
        LocalDate day = LocalDate.parse("2026-02-01");
        UUID first = run(day);
        UUID second = run(day);

        repository.saveFinding(day, finding("old detail"), first, NOW);
        repository.saveFinding(day, finding("new detail"), second, NOW);

        assertThat(repository.findings(day))
                .singleElement()
                .satisfies(
                        stored -> {
                            assertThat(stored.finding().detail()).isEqualTo("new detail");
                            assertThat(stored.lastRunId()).isEqualTo(second);
                            assertThat(stored.status()).isEqualTo(FindingStatus.OPEN);
                        });
    }

    @Test
    void aClearedFindingFoundAgainIsOpenAgain() {
        LocalDate day = LocalDate.parse("2026-02-02");
        UUID first = run(day);
        repository.saveFinding(day, finding("x"), first, NOW);
        UUID second = run(day);

        assertThat(repository.clearUnseen(day, second, NOW)).isEqualTo(1);
        assertThat(only(day).status()).isEqualTo(FindingStatus.CLEARED);

        repository.saveFinding(day, finding("x"), run(day), NOW);
        assertThat(only(day).status()).isEqualTo(FindingStatus.OPEN);
        assertThat(only(day).clearedAt()).isNull();
    }

    /** RESOLVED is a human's word: found again, it stays; the job never clears it. */
    @Test
    void aResolvedFindingStaysResolved() {
        LocalDate day = LocalDate.parse("2026-02-03");
        repository.saveFinding(day, finding("x"), run(day), NOW);
        resolveByHand(day);

        UUID again = run(day);
        repository.saveFinding(day, finding("x"), again, NOW);
        repository.clearUnseen(day, run(day), NOW);

        assertThat(only(day).status()).isEqualTo(FindingStatus.RESOLVED);
    }

    @Test
    void aRunFinishesOnce() {
        UUID id = run(LocalDate.parse("2026-02-04"));

        assertThat(repository.finishRun(id, NOW, 3, 2, 1)).isTrue();
        assertThat(repository.finishRun(id, NOW, 9, 9, 9)).isFalse();
    }

    /**
     * A human's write: payment_app has no grant for it, so as the schema's owner, standing in for
     * an operator's role.
     */
    private static void resolveByHand(LocalDate day) {
        try (Connection owner =
                DriverManager.getConnection(
                        ServicePostgres.jdbcUrl("payment"),
                        "payment_migrator",
                        "payment_migrator")) {
            DSL.using(owner, SQLDialect.POSTGRES)
                    .update(RECONCILIATION_FINDING)
                    .set(RECONCILIATION_FINDING.STATUS, FindingStatus.RESOLVED.name())
                    .set(RECONCILIATION_FINDING.RESOLVED_AT, Timestamps.toColumn(NOW))
                    .set(RECONCILIATION_FINDING.RESOLUTION, "Refunded by hand in the dashboard")
                    .where(RECONCILIATION_FINDING.DAY.eq(day))
                    .execute();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private UUID run(LocalDate day) {
        UUID id = UuidV7.generate();
        repository.insertRun(id, day, Look.FIRST, NOW);
        return id;
    }

    private StoredFinding only(LocalDate day) {
        assertThat(repository.findings(day)).hasSize(1);
        return repository.findings(day).getFirst();
    }

    private static Finding finding(String detail) {
        return new Finding("pi_repo", FindingKind.CHARGE_MISSING, false, detail);
    }
}
