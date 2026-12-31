package io.github.technoflask.flowpay.reporting.summary.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verifyNoInteractions;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.technoflask.flowpay.platform.authz.PolicyDeniedException;
import io.github.technoflask.flowpay.reporting.ServiceTest;
import io.github.technoflask.flowpay.reporting.stock.persistence.WalletRepository;
import io.github.technoflask.flowpay.reporting.stock.usecase.ReadStockTotals;
import io.github.technoflask.flowpay.reporting.summary.domain.Summary;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The summary's use case without HTTP, so without the path's gate: its own guard, its audit record
 * and its one snapshot. What it returns is {@code SummaryApiTest}'s.
 */
class ReadSummaryTest extends ServiceTest {

    private static final Logger AUDIT =
            (Logger) LoggerFactory.getLogger("io.github.technoflask.flowpay.authz.audit");

    @Autowired private ReadSummary readSummary;
    @Autowired private WalletRepository wallets;
    @Autowired private PlatformTransactionManager transactions;
    @MockitoSpyBean private ReadStockTotals stocks;

    private final ListAppender<ILoggingEvent> audited = new ListAppender<>();

    @BeforeEach
    void recordTheAudit() {
        audited.start();
        AUDIT.addAppender(audited);
    }

    @AfterEach
    void signOut() {
        AUDIT.detachAppender(audited);
        SecurityContextHolder.clearContext();
    }

    /** ADR-0010: the second guard, so an endpoint mounted outside the prefix is still guarded. */
    @Test
    void aCallerWhoIsNotAdminIsRefusedBeforeAnythingIsRead() {
        signIn(UUID.randomUUID(), "ops");

        assertThatThrownBy(() -> readSummary.read(7))
                .isInstanceOfSatisfying(
                        PolicyDeniedException.class,
                        denied ->
                                assertThat(denied.deny().reason())
                                        .isEqualTo("REPORTING_ADMIN_ONLY"));
        verifyNoInteractions(stocks);
    }

    /** ADR-0010: what staff looked at is on record. */
    @Test
    void anAdminsReadIsAudited() {
        UUID admin = UUID.randomUUID();
        signIn(admin, "admin");

        readSummary.read(7);

        assertThat(audited.list)
                .singleElement()
                .satisfies(
                        event ->
                                assertThat(event.getKeyValuePairs())
                                        .extracting(pair -> pair.key + "=" + pair.value)
                                        .contains(
                                                "authz.decision=permit",
                                                "authz.action=VIEW_SUMMARY",
                                                "authz.customerId=" + admin));
    }

    /**
     * A Wallet provisioned while the summary is being read isn't in it: the second count, after the
     * Wallet is committed, is still the first's.
     */
    @Test
    void everyReadSeesOneSnapshot() {
        signIn(UUID.randomUUID(), "admin");
        TransactionTemplate another = new TransactionTemplate(transactions);
        another.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        AtomicLong before = new AtomicLong();
        doAnswer(
                        count -> {
                            before.set((long) count.callRealMethod());
                            another.executeWithoutResult(
                                    status -> wallets.insert(UUID.randomUUID(), LocalDate.EPOCH));
                            return count.callRealMethod();
                        })
                .when(stocks)
                .wallets();

        Summary summary = readSummary.read(7);

        assertThat(summary.wallets()).isEqualTo(before.get());
        assertThat(wallets.count()).isGreaterThan(before.get());
    }

    private static void signIn(UUID customerId, String role) {
        Jwt jwt =
                Jwt.withTokenValue("token")
                        .header("alg", "ES256")
                        .subject(customerId.toString())
                        .build();
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new JwtAuthenticationToken(
                                jwt, AuthorityUtils.createAuthorityList("ROLE_" + role)));
    }
}
