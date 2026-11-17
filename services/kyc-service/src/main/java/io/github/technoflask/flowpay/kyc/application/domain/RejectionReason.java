package io.github.technoflask.flowpay.kyc.application.domain;

import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * Why a KYC Application was Rejected: a fixed set of codes, stored by name ({@code
 * ck_kyc_application_rejection_reason_code}). Only codes the Customer can act on carry a message
 * for them.
 */
@RequiredArgsConstructor
public enum RejectionReason {
    PAN_INOPERATIVE("Link your PAN to Aadhaar, then submit again."),
    IDENTITY_MISMATCH(null),
    /** Never shown: it would reveal that the PAN is Verified for another Customer. */
    DUPLICATE_PAN(null);

    private final @Nullable String customerMessage;

    /** Empty when the reason is not Customer-visible. */
    public Optional<String> customerMessage() {
        return Optional.ofNullable(customerMessage);
    }
}
