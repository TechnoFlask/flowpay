package io.github.technoflask.flowpay.wallet.wallet.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.wallet.limit.domain.LimitTierName;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WalletTest {

    private static final Instant NOW = Instant.parse("2026-11-10T10:00:00Z");

    @Test
    void aNewWalletIsOpenOnItsTier() {
        UUID customer = UUID.randomUUID();
        Handle handle = new Handle("lucky.comet.04217@flowpay");

        Wallet wallet = Wallet.provision(customer, handle, LimitTierName.REGULAR, NOW);

        assertThat(wallet.customerId()).isEqualTo(customer);
        assertThat(wallet.handle()).isEqualTo(handle);
        assertThat(wallet.status()).isEqualTo(WalletStatus.OPEN);
        assertThat(wallet.limitTier()).isEqualTo(LimitTierName.REGULAR);
        assertThat(wallet.provisionedAt()).isEqualTo(NOW);
    }

    @Test
    void anotherHandleKeepsEverythingElse() {
        Wallet wallet =
                Wallet.provision(
                        UUID.randomUUID(),
                        new Handle("lucky.comet.04217@flowpay"),
                        LimitTierName.REGULAR,
                        NOW);
        Handle other = new Handle("brave.otter.00001@flowpay");

        assertThat(wallet.withHandle(other))
                .isEqualTo(
                        new Wallet(
                                wallet.id(),
                                wallet.customerId(),
                                other,
                                wallet.status(),
                                wallet.limitTier(),
                                wallet.provisionedAt()));
    }
}
