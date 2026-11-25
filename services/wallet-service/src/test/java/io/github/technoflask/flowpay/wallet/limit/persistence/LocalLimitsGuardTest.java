package io.github.technoflask.flowpay.wallet.limit.persistence;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * The guard's rule (S-25.7). The mark itself is read from the real database by the e2e test, whose
 * stack runs {@code db/local}; the shared test database never gets local limits, because every
 * other limit test depends on production's numbers.
 */
class LocalLimitsGuardTest {

    @Test
    void anUnmarkedDatabaseStartsEverywhere() {
        assertThatCode(() -> LocalLimitsGuard.check(false, false)).doesNotThrowAnyException();
    }

    @Test
    void aMarkedDatabaseStartsInLocalAndE2e() {
        assertThatCode(() -> LocalLimitsGuard.check(true, true)).doesNotThrowAnyException();
    }

    @Test
    void aMarkedDatabaseRefusesToStartAnywhereElse() {
        assertThatThrownBy(() -> LocalLimitsGuard.check(true, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("only in the local and e2e");
    }
}
