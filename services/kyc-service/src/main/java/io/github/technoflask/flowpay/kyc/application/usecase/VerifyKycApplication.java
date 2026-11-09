package io.github.technoflask.flowpay.kyc.application.usecase;

import io.github.technoflask.flowpay.contracts.kyc.KycRejected;
import io.github.technoflask.flowpay.contracts.kyc.KycVerified;
import io.github.technoflask.flowpay.kyc.application.crypto.EvidenceCipher;
import io.github.technoflask.flowpay.kyc.application.crypto.EvidenceDecryptionException;
import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;
import io.github.technoflask.flowpay.kyc.application.domain.KycApplication;
import io.github.technoflask.flowpay.kyc.application.domain.KycHistory;
import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionRules;
import io.github.technoflask.flowpay.kyc.application.persistence.KycApplicationRepository;
import io.github.technoflask.flowpay.kyc.application.persistence.KycEvidenceRepository;
import io.github.technoflask.flowpay.kyc.application.registry.IdentityRegistry;
import io.github.technoflask.flowpay.kyc.application.registry.RegistryAnswer;
import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.NonRetryableEventException;
import io.github.technoflask.flowpay.platform.events.PreparedEventHandler;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Verifies a submitted KYC Application against the Identity Registry (#10), triggered by its own
 * {@link KycApplicationSubmitted} event.
 *
 * <p>Two steps, so the registry call holds no transaction (decided in #10):
 *
 * <ol>
 *   <li>{@link #prepare}, outside any transaction: skip an application that is no longer Submitted,
 *       open its evidence and ask the registry. Read-only, so repeating it is harmless. A registry
 *       failure propagates: the application stays Submitted and the event is retried, then sent to
 *       the DLT.
 *   <li>{@link #handle}, in the inbox transaction: re-check the status, decide, record it and
 *       announce it. A Confirmed PAN that is already Verified for another application is Rejected
 *       as {@code DUPLICATE_PAN}; if two verifications race past that check, the index refuses the
 *       second, and its retry finds the winner.
 * </ol>
 */
@Service
public class VerifyKycApplication
        implements PreparedEventHandler<KycApplicationSubmitted, VerifyKycApplication.Prepared> {

    private static final Logger log = LoggerFactory.getLogger(VerifyKycApplication.class);

    private final KycApplicationRepository applications;
    private final KycEvidenceRepository evidence;
    private final EvidenceCipher cipher;
    private final IdentityRegistry registry;
    private final Outbox outbox;
    private final SubmissionRules rules;
    private final Clock clock;

    VerifyKycApplication(
            KycApplicationRepository applications,
            KycEvidenceRepository evidence,
            EvidenceCipher cipher,
            IdentityRegistry registry,
            Outbox outbox,
            SubmissionRules rules,
            Clock clock) {
        this.applications = applications;
        this.evidence = evidence;
        this.cipher = cipher;
        this.registry = registry;
        this.outbox = outbox;
        this.rules = rules;
        this.clock = clock;
    }

    /** What the first step found. */
    public sealed interface Prepared {}

    /** Already decided when the event arrived: nothing to do. */
    public record AlreadyDecided() implements Prepared {}

    /**
     * The registry's answer.
     *
     * @param at when it answered: the decision's time (decided in #10)
     */
    public record Answered(RegistryAnswer answer, Instant at) implements Prepared {

        public Answered {
            Objects.requireNonNull(answer, "answer");
            Objects.requireNonNull(at, "at");
        }
    }

    /**
     * @throws NonRetryableEventException if the application or its evidence is missing, or the
     *     evidence can't be opened: retrying can't help, so the event goes to the DLT at once
     * @throws
     *     io.github.technoflask.flowpay.kyc.application.registry.IdentityRegistryUnavailableException
     *     if the registry could not answer, after its own retries
     */
    @Override
    public Prepared prepare(ConsumedEvent<KycApplicationSubmitted> event) {
        UUID id = event.payload().applicationId();
        KycApplication application =
                applications
                        .find(id)
                        .orElseThrow(
                                () -> new NonRetryableEventException("No KYC application " + id));
        if (!application.isOpen()) {
            return new AlreadyDecided();
        }
        RegistryAnswer answer = registry.check(details(id));
        // Postgres keeps microseconds: truncated, the stored decision equals this one.
        return new Answered(answer, clock.instant().truncatedTo(ChronoUnit.MICROS));
    }

    private IdentityDetails details(UUID applicationId) {
        try {
            return cipher.open(
                    applicationId,
                    evidence.find(applicationId)
                            .orElseThrow(
                                    () ->
                                            new NonRetryableEventException(
                                                    "No evidence for KYC application "
                                                            + applicationId)));
        } catch (EvidenceDecryptionException e) {
            // A missing key or a tampered row: fix it, then re-drive the DLT.
            throw new NonRetryableEventException(
                    "Cannot open the evidence of KYC application " + applicationId, e);
        }
    }

    @Override
    public void handle(ConsumedEvent<KycApplicationSubmitted> event, Prepared prepared) {
        UUID id = event.payload().applicationId();
        if (!(prepared instanceof Answered(RegistryAnswer answer, Instant at))) {
            log.info("KYC application {} was already decided; skipping", id);
            return;
        }
        // Read again: another delivery may have decided it since prepare.
        KycApplication application = applications.find(id).orElseThrow();
        if (!application.isOpen()) {
            log.info("KYC application {} was decided meanwhile; skipping", id);
            return;
        }
        KycApplication decided =
                switch (answer) {
                    case RegistryAnswer.Denied(RejectionReason reason) ->
                            application.reject(reason, at);
                    case RegistryAnswer.Confirmed() ->
                            applications.panVerifiedElsewhere(id)
                                    ? application.reject(RejectionReason.DUPLICATE_PAN, at)
                                    : application.verify(at);
                };
        if (!applications.decide(decided)) {
            log.info("KYC application {} was decided meanwhile; skipping", id);
            return;
        }
        log.info(
                "KYC application {} is {}{}",
                id,
                decided.status(),
                decided.rejectionReason().map(r -> " (" + r + ")").orElse(""));
        announce(decided, at);
    }

    private void announce(KycApplication decided, Instant at) {
        switch (decided.status()) {
            case VERIFIED ->
                    outbox.append(
                            event(
                                    decided,
                                    KycVerified.TYPE,
                                    KycVerified.VERSION,
                                    new KycVerified(decided.customerId(), at)));
            case REJECTED -> {
                outbox.append(
                        event(
                                decided,
                                KycRejected.TYPE,
                                KycRejected.VERSION,
                                new KycRejected(decided.customerId(), at)));
                // Reads this transaction's own update, so the new rejection is counted.
                KycHistory history = applications.history(decided.customerId());
                if (history.reachedReviewCap(rules)) {
                    log.info("Customer {} is Review Required", decided.customerId());
                    outbox.append(
                            new KycReviewRequired(
                                            decided.customerId(),
                                            decided.id(),
                                            history.rejectionCount(),
                                            at)
                                    .toOutboxEvent());
                }
            }
            case SUBMITTED -> throw new IllegalStateException("Not decided: " + decided);
        }
    }

    /** A public event (payload in {@code libs/contracts}), keyed by the application id. */
    private static OutboxEvent event(
            KycApplication decided, String type, int version, Object payload) {
        return new OutboxEvent(
                KycApplicationSubmitted.AGGREGATE_TYPE, decided.id(), type, version, payload);
    }
}
