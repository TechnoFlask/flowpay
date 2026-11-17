package io.github.technoflask.flowpay.kyc.application.api.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * The body of {@code POST /v1/kyc/applications}. Only presence is checked here; the domain value
 * objects normalise each field and apply its rules (D3), so the rules live in one place.
 *
 * @param dateOfBirth {@code yyyy-MM-dd}; a string, so a bad date is a 422 on its field rather than
 *     an unreadable body
 */
public record SubmitKycApplicationRequest(
        @NotBlank String legalName, @NotBlank String dateOfBirth, @NotBlank String pan) {

    /** The fields are PII: never printed. */
    @Override
    public String toString() {
        return "SubmitKycApplicationRequest[***]";
    }
}
