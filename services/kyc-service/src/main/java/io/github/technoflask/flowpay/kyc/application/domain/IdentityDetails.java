package io.github.technoflask.flowpay.kyc.application.domain;

import java.util.Objects;

/**
 * What the Customer submits for verification. Stored only as encrypted evidence; its {@code
 * toString} is made of the parts' masked forms, so it is safe to log.
 */
public record IdentityDetails(LegalName legalName, DateOfBirth dateOfBirth, Pan pan) {

    public IdentityDetails {
        Objects.requireNonNull(legalName, "legalName");
        Objects.requireNonNull(dateOfBirth, "dateOfBirth");
        Objects.requireNonNull(pan, "pan");
    }
}
