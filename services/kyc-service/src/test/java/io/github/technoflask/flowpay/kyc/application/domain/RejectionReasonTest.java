package io.github.technoflask.flowpay.kyc.application.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RejectionReasonTest {

    @Test
    void panInoperativeTellsTheCustomerWhatToDo() {
        assertThat(RejectionReason.PAN_INOPERATIVE.customerMessage())
                .contains("Link your PAN to Aadhaar, then submit again.");
    }

    @Test
    void identityMismatchIsNotShown() {
        assertThat(RejectionReason.IDENTITY_MISMATCH.customerMessage()).isEmpty();
    }

    /** Showing it would reveal that the PAN is Verified for another Customer. */
    @Test
    void duplicatePanIsNotShown() {
        assertThat(RejectionReason.DUPLICATE_PAN.customerMessage()).isEmpty();
    }
}
