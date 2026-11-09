package io.github.technoflask.flowpay.kyc.application.domain;

/** Verified and Rejected are terminal. Stored by name ({@code ck_kyc_application_status}). */
public enum KycStatus {
    SUBMITTED,
    VERIFIED,
    REJECTED
}
