package io.github.technoflask.flowpay.kyc.application.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class IdentityDetailsTest {

    private static final LocalDate TODAY = LocalDate.parse("2026-11-09");

    private final IdentityDetails details =
            new IdentityDetails(
                    LegalName.parse("Asha Verma"),
                    DateOfBirth.of(LocalDate.parse("1990-05-17"), TODAY),
                    Pan.parse("ABCPE1234F"));

    @Test
    void toStringCarriesNoPii() {
        assertThat(details.toString())
                .doesNotContain("Asha", "Verma", "1990", "05-17", "ABCPE", "1234F")
                .isEqualTo(
                        "IdentityDetails[legalName=LegalName[A. V.],"
                                + " dateOfBirth=DateOfBirth[****-**-**], pan=Pan[***]]");
    }

    @Test
    void requiresEveryPart() {
        assertThatThrownBy(() -> new IdentityDetails(null, details.dateOfBirth(), details.pan()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IdentityDetails(details.legalName(), null, details.pan()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(
                        () -> new IdentityDetails(details.legalName(), details.dateOfBirth(), null))
                .isInstanceOf(NullPointerException.class);
    }
}
