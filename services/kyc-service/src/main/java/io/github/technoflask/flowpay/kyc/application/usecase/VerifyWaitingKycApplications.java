package io.github.technoflask.flowpay.kyc.application.usecase;

import io.github.technoflask.flowpay.kyc.application.domain.KycApplication;
import io.github.technoflask.flowpay.kyc.application.persistence.KycApplicationRepository;
import io.github.technoflask.flowpay.platform.Alerts;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Asks the Identity Registry again about every application still waiting for a decision. After an
 * outage they are all decided without anyone's help; if the registry fails for one application
 * only, only that one keeps waiting. It never needs to know which of the two it is.
 *
 * <p>It alerts while an application has waited too long, once per {@link #REMINDER}, however many
 * are waiting. When it last alerted is kept in memory: a restart may repeat an alert early, never
 * lose one.
 *
 * <p>Safe to run beside the event consumer and other replicas: {@link VerifyKycApplication} decides
 * an application once.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class VerifyWaitingKycApplications {

    static final Duration REMINDER = Duration.ofHours(24);

    private final KycApplicationRepository applications;
    private final VerifyKycApplication verification;
    private final TransactionTemplate transaction;
    private final Settings settings;
    private final Clock clock;

    /** Null while nothing has waited too long. */
    private @Nullable Instant alertedAt;

    /**
     * From {@code flowpay.kyc.waiting-applications}.
     *
     * @param checkInterval the pause between two runs
     * @param askAgainAfter how long after its submission an application counts as waiting; before
     *     that its event is probably still being handled
     * @param alertAfter how long an application may wait before a human is alerted
     */
    @ConfigurationProperties("flowpay.kyc.waiting-applications")
    public record Settings(Duration checkInterval, Duration askAgainAfter, Duration alertAfter) {}

    /** One run over all of them, oldest first. */
    public synchronized void verifyAll() {
        for (KycApplication waiting : waitingFor(settings.askAgainAfter())) {
            if (Thread.currentThread().isInterrupted()) {
                return; // the service is stopping
            }
            verify(waiting.id());
        }
        alertIfAnyWaitedTooLong();
    }

    /** One application's failure must not stop the ones behind it. */
    private void verify(UUID id) {
        try {
            VerifyKycApplication.Prepared prepared = verification.prepare(id);
            transaction.executeWithoutResult(_ -> verification.handle(id, prepared));
        } catch (RuntimeException e) {
            // The type only: a database message can hold row values (ADR-0007).
            log.warn(
                    "KYC application {} could not be verified, trying again in {}: {}",
                    id,
                    settings.checkInterval(),
                    e.getClass().getName());
        }
    }

    private void alertIfAnyWaitedTooLong() {
        List<KycApplication> overdue = waitingFor(settings.alertAfter());
        if (overdue.isEmpty()) {
            alertedAt = null;
            return;
        }
        Instant now = clock.instant();
        if (alertedAt != null && now.isBefore(alertedAt.plus(REMINDER))) {
            return;
        }
        alertedAt = now;
        KycApplication oldest = overdue.getFirst();
        log.error(
                Alerts.ALERT,
                "{} KYC applications have waited over {} for a decision. The oldest is {},"
                        + " submitted at {}. They are still tried every {}; the warnings about it"
                        + " say why it fails",
                overdue.size(),
                settings.alertAfter(),
                oldest.id(),
                oldest.submittedAt(),
                settings.checkInterval());
    }

    private List<KycApplication> waitingFor(Duration atLeast) {
        return applications.openSubmittedUntil(clock.instant().minus(atLeast));
    }
}
