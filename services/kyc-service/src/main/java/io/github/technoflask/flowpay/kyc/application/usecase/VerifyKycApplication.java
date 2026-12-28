package io.github.technoflask.flowpay.kyc.application.usecase;

import io.github.technoflask.flowpay.contracts.events.kyc.KycRejected;
import io.github.technoflask.flowpay.contracts.events.kyc.KycVerified;
import io.github.technoflask.flowpay.kyc.application.crypto.EvidenceCipher;
import io.github.technoflask.flowpay.kyc.application.crypto.EvidenceDecryptionException;
import io.github.technoflask.flowpay.kyc.application.crypto.PanHmac;
import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;
import io.github.technoflask.flowpay.kyc.application.domain.KycApplication;
import io.github.technoflask.flowpay.kyc.application.domain.KycHistory;
import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionRules;
import io.github.technoflask.flowpay.kyc.application.persistence.KycApplicationRepository;
import io.github.technoflask.flowpay.kyc.application.persistence.KycEvidenceRepository;
import io.github.technoflask.flowpay.kyc.application.registry.IdentityRegistry;
import io.github.technoflask.flowpay.kyc.application.registry.IdentityRegistryUnavailableException;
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
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Verifies a submitted KYC Application against the Identity Registry (#10), triggered by its own
 * {@link KycApplicationSubmitted} event.
 *
 * <p>Two steps, so the registry call holds no transaction (decided in #10):
 *
 * <ol>
 *   <li>{@link #prepare}, outside any transaction: skip an application that is no longer Submitted,
 *       open its evidence and ask the registry. Read-only, so repeating it is harmless.
 *   <li>{@link #handle}, in the inbox transaction: re-check the status, decide, record it and
 *       announce it. A Confirmed PAN that is already Verified for another application is Rejected
 *       as {@code DUPLICATE_PAN}; if two verifications race past that check, the index refuses the
 *       second, and its retry finds the winner.
 * </ol>
 *
 * <p>If the registry can't answer, the application steps aside: it stays Submitted, the event is
 * done, and {@link VerifyWaitingKycApplications} asks again later. Applications don't depend on
 * each other, so none has to wait in the queue behind one that can't be answered.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class VerifyKycApplication
        implements PreparedEventHandler<KycApplicationSubmitted, VerifyKycApplication.Prepared> {

    private final KycApplicationRepository applications;
    private final KycEvidenceRepository evidence;
    private final EvidenceCipher cipher;
    private final PanHmac panHmac;
    private final IdentityRegistry registry;
    private final Outbox outbox;
    private final SubmissionRules rules;
    private final Clock clock;

    /** What the first step found. */
    public sealed interface Prepared {}

    /** Already decided before the registry was asked: nothing to do. */
    public record AlreadyDecided() implements Prepared {}

    /** The registry could not answer, after its own retries: the application steps aside. */
    public record Unanswered() implements Prepared {}

    /**
     * The registry's answer.
     *
     * @param at when it answered: the decision's time (decided in #10)
     * @param panHmac the PAN's fingerprint, for the duplicate check ({@code handle} has no
     *     evidence)
     */
    public record Answered(RegistryAnswer answer, Instant at, PanHmac.Digest panHmac)
            implements Prepared {

        public Answered {
            Objects.requireNonNull(answer, "answer");
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(panHmac, "panHmac");
        }
    }

    /**
     * @throws NonRetryableEventException if the application or its evidence is missing, or the
     *     evidence can't be opened: retrying can't help, so the event goes to the DLT at once
     */
    @Override
    public Prepared prepare(ConsumedEvent<KycApplicationSubmitted> event) {
        return prepare(event.payload().applicationId());
    }

    @Override
    public void handle(ConsumedEvent<KycApplicationSubmitted> event, Prepared prepared) {
        handle(event.payload().applicationId(), prepared);
    }

    /** The first step, whoever asks for it: the event or the job. */
    Prepared prepare(UUID id) {
        KycApplication application =
                applications
                        .find(id)
                        .orElseThrow(
                                () -> new NonRetryableEventException("No KYC application " + id));
        if (!application.isOpen()) {
            return new AlreadyDecided();
        }
        IdentityDetails details = details(id);
        RegistryAnswer answer;
        try {
            answer = registry.check(details);
        } catch (IdentityRegistryUnavailableException e) {
            // The message is safe to log: it never carries identity details.
            log.warn("KYC application {} got no answer: {}", id, e.getMessage());
            return new Unanswered();
        }
        // Postgres keeps microseconds: truncated, the stored decision equals this one.
        return new Answered(
                answer,
                clock.instant().truncatedTo(ChronoUnit.MICROS),
                panHmac.digest(details.pan()));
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
            // A missing key or a tampered row. Once it is fixed, the job verifies the application.
            throw new NonRetryableEventException(
                    "Cannot open the evidence of KYC application " + applicationId, e);
        }
    }

    /** The second step. Call it inside a transaction: the decision and its events go together. */
    void handle(UUID id, Prepared prepared) {
        switch (prepared) {
            case AlreadyDecided _ ->
                    log.info("KYC application {} was already decided; skipping", id);
            case Unanswered _ ->
                    log.info("KYC application {} stays Submitted; it is asked about again", id);
            case Answered answered -> decide(id, answered);
        }
    }

    private void decide(UUID id, Answered answered) {
        Instant at = answered.at();
        // Read again: another delivery or the job may have decided it since prepare.
        KycApplication application = applications.find(id).orElseThrow();
        if (!application.isOpen()) {
            log.info("KYC application {} was decided meanwhile; skipping", id);
            return;
        }
        KycApplication decided =
                switch (answered.answer()) {
                    case RegistryAnswer.Denied(RejectionReason reason) ->
                            application.reject(reason, at);
                    case RegistryAnswer.Confirmed() ->
                            applications.panAlreadyVerified(answered.panHmac())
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
                KycHistory history = new KycHistory(applications.history(decided.customerId()));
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
