package io.github.technoflask.flowpay.kyc.application.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DateOfBirthTest {

    private static final LocalDate TODAY = LocalDate.parse("2026-11-09");

    @Test
    void acceptsAnAdult() {
        LocalDate date = LocalDate.parse("1990-05-17");

        assertThat(DateOfBirth.of(date, TODAY).value()).isEqualTo(date);
    }

    @Test
    void parsesAnIsoDateWithTheAgeRules() {
        assertThat(DateOfBirth.parse("1990-04-12", TODAY).value())
                .isEqualTo(LocalDate.of(1990, 4, 12));
        assertThatThrownBy(() -> DateOfBirth.parse(TODAY.plusDays(1).toString(), TODAY))
                .isInstanceOf(InvalidIdentityDetailException.class)
                .hasMessage("dateOfBirth must not be in the future");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "12-04-1990", "1990-4-12", "1990-02-30", "1990-04-12T00:00"})
    void refusesAnythingButARealIsoDateWithoutQuotingIt(String raw) {
        assertThatThrownBy(() -> DateOfBirth.parse(raw, TODAY))
                .isInstanceOfSatisfying(
                        InvalidIdentityDetailException.class,
                        e -> {
                            assertThat(e.field()).isEqualTo("dateOfBirth");
                            assertThat(e.rule()).isEqualTo("must be a real date as yyyy-MM-dd");
                            assertThat(e.getCause()).isNull();
                        });
    }

    @Test
    void aNullIsABug() {
        assertThatThrownBy(() -> new DateOfBirth(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void rejectsTheFuture() {
        assertThatThrownBy(() -> DateOfBirth.of(TODAY.plusDays(1), TODAY))
                .isInstanceOf(InvalidIdentityDetailException.class)
                .hasMessage("dateOfBirth must not be in the future");
    }

    @Test
    void acceptsAnEighteenthBirthdayToday() {
        assertThat(DateOfBirth.of(TODAY.minusYears(18), TODAY)).isNotNull();
    }

    @Test
    void rejectsAMinor() {
        assertThatThrownBy(() -> DateOfBirth.of(TODAY.minusYears(18).plusDays(1), TODAY))
                .isInstanceOf(InvalidIdentityDetailException.class)
                .hasMessage("dateOfBirth must be at least 18 years ago");
    }

    /** Born on 29 February: 18 only from 1 March in a non-leap year. */
    @Test
    void leapDayBirthdaysTurnEighteenOnTheFirstOfMarch() {
        LocalDate leapDay = LocalDate.parse("2008-02-29");

        assertThatThrownBy(() -> DateOfBirth.of(leapDay, LocalDate.parse("2026-02-28")))
                .isInstanceOf(InvalidIdentityDetailException.class);
        assertThat(DateOfBirth.of(leapDay, LocalDate.parse("2026-03-01"))).isNotNull();
    }

    @Test
    void acceptsAHundredAndTwenty() {
        assertThat(DateOfBirth.of(TODAY.minusYears(121).plusDays(1), TODAY)).isNotNull();
    }

    @Test
    void rejectsOlderThanAHundredAndTwenty() {
        assertThatThrownBy(() -> DateOfBirth.of(TODAY.minusYears(121), TODAY))
                .isInstanceOf(InvalidIdentityDetailException.class)
                .hasMessage("dateOfBirth must be at most 120 years ago");
    }

    @Test
    void isMasked() {
        assertThat(DateOfBirth.of(LocalDate.parse("1990-05-17"), TODAY))
                .hasToString("DateOfBirth[****-**-**]");
    }
}
