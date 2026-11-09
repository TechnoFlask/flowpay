package io.github.technoflask.flowpay.kyc.application.usecase;

import io.github.technoflask.flowpay.kyc.application.crypto.EvidenceCipher;
import io.github.technoflask.flowpay.kyc.application.crypto.PanHmac;
import io.github.technoflask.flowpay.kyc.application.domain.DateOfBirth;
import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;
import io.github.technoflask.flowpay.kyc.application.domain.KycApplication;
import io.github.technoflask.flowpay.kyc.application.domain.LegalName;
import io.github.technoflask.flowpay.kyc.application.domain.Pan;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionRules;
import io.github.technoflask.flowpay.kyc.application.persistence.KycApplicationRepository;
import io.github.technoflask.flowpay.kyc.application.persistence.KycEvidenceRepository;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A Customer submits their identity details for verification (#9).
 *
 * <p>One transaction: the application, its evidence and the {@link KycApplicationSubmitted} event
 * commit together or not at all. A refused submission writes nothing.
 */
@Service
public class SubmitKycApplication {

    /** A Customer's age is counted on the date in India. */
    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final KycApplicationRepository applications;
    private final KycEvidenceRepository evidence;
    private final EvidenceCipher cipher;
    private final PanHmac panHmac;
    private final Outbox outbox;
    private final SubmissionRules rules;
    private final Clock clock;

    SubmitKycApplication(
            KycApplicationRepository applications,
            KycEvidenceRepository evidence,
            EvidenceCipher cipher,
            PanHmac panHmac,
            Outbox outbox,
            SubmissionRules rules,
            Clock clock) {
        this.applications = applications;
        this.evidence = evidence;
        this.cipher = cipher;
        this.panHmac = panHmac;
        this.outbox = outbox;
        this.rules = rules;
        this.clock = clock;
    }

    /**
     * The details as the Customer sent them; they are normalised and validated here.
     *
     * @param customerId the caller's JWT {@code sub} (ADR-0009)
     */
    public record Command(UUID customerId, String legalName, LocalDate dateOfBirth, String pan) {

        public Command {
            Objects.requireNonNull(customerId, "customerId");
        }

        /** The details are PII: never printed. */
        @Override
        public String toString() {
            return "Command[customerId=" + customerId + "]";
        }
    }

    public sealed interface Result {}

    public record Submitted(KycApplication application) implements Result {}

    /** Nothing was written. */
    public record Refused(SubmissionCheck.Refusal refusal) implements Result {}

    /**
     * @throws io.github.technoflask.flowpay.kyc.application.domain.InvalidIdentityDetailException
     *     if a detail is invalid; checked before the refusals, and nothing is written
     */
    @Transactional
    public Result handle(Command command) {
        // Postgres keeps microseconds: truncated, the returned application equals the row.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        IdentityDetails details =
                new IdentityDetails(
                        LegalName.parse(command.legalName()),
                        DateOfBirth.of(command.dateOfBirth(), LocalDate.ofInstant(now, INDIA)),
                        Pan.parse(command.pan()));

        if (applications.history(command.customerId()).checkSubmission(now, rules)
                instanceof SubmissionCheck.Refusal refusal) {
            return new Refused(refusal);
        }

        KycApplication application = KycApplication.submit(command.customerId(), now);
        // The history read cannot see a racing submission that has not committed yet; the open
        // index can, and lets only one of them in.
        if (!applications.insertIfNoneOpen(application, panHmac.digest(details.pan()))) {
            return new Refused(new SubmissionCheck.ApplicationOpen());
        }
        evidence.insert(application.id(), cipher.seal(application.id(), details));
        outbox.append(
                new KycApplicationSubmitted(application.id(), application.customerId())
                        .toOutboxEvent());
        return new Submitted(application);
    }
}
