package io.github.technoflask.flowpay.wallet;

import io.github.technoflask.flowpay.contracts.kyc.KycVerified;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.time.Instant;
import java.util.UUID;
import org.jooq.CloseableDSLContext;
import org.jooq.impl.DSL;
import org.springframework.transaction.support.TransactionTemplate;

/** Wallets for tests that move money: provisioned the real way, frozen the only way M2 can. */
public final class TestWallets {

    private TestWallets() {}

    /** A new Customer's OPEN Wallet with its empty Main Balance, committed. */
    public static Wallet provision(ProvisionWallet provision, TransactionTemplate tx) {
        UUID customer = UUID.randomUUID();
        ProvisionWallet.Result result =
                tx.execute(status -> provision.provision(new KycVerified(customer, Instant.now())));
        return ((ProvisionWallet.Provisioned) result).wallet();
    }

    /**
     * Sets the status as {@code wallet_migrator}: nothing in M2 changes it, so {@code wallet_app}
     * has no UPDATE on {@code wallet}.
     */
    public static void setStatus(UUID walletId, WalletStatus status) {
        try (CloseableDSLContext migrator =
                DSL.using(
                        ServicePostgres.jdbcUrl("wallet"), "wallet_migrator", "wallet_migrator")) {
            migrator.execute(
                    "UPDATE wallet SET status = {0} WHERE id = {1}",
                    DSL.val(status.name()), DSL.val(walletId));
        }
    }
}
