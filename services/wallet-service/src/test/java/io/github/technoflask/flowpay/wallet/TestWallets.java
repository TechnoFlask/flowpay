package io.github.technoflask.flowpay.wallet;

import io.github.technoflask.flowpay.contracts.events.kyc.KycVerified;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.funding.usecase.FundWallet;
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
     * A new Wallet funded with this amount, committed. Funding moves no Transfer Limit; it counts
     * only towards the Balance Cap.
     */
    public static Wallet funded(
            ProvisionWallet provision,
            TransactionTemplate tx,
            FundWallet fundWallet,
            String amount) {
        Wallet wallet = provision(provision, tx);
        fund(fundWallet, wallet, amount);
        return wallet;
    }

    /** Funds an existing Wallet with this amount: a Completed Funding, committed. */
    public static void fund(FundWallet fundWallet, Wallet wallet, String amount) {
        FundWallet.Result result = fundWallet.fund(wallet.customerId(), TestMoney.inr(amount));
        if (!(result instanceof FundWallet.Completed)) {
            throw new IllegalStateException("Funding the test Wallet was declined: " + result);
        }
    }

    /**
     * Retires the Wallet's current Handle and gives it a new one, as {@code wallet_migrator}: the
     * one-time Handle change is not built yet, so {@code wallet_app} cannot do it.
     */
    public static void changeHandle(UUID walletId, String newHandle) {
        try (CloseableDSLContext migrator =
                DSL.using(
                        ServicePostgres.jdbcUrl("wallet"), "wallet_migrator", "wallet_migrator")) {
            migrator.transaction(
                    config -> {
                        DSL.using(config)
                                .execute(
                                        "UPDATE handle SET retired_at = now() WHERE wallet_id = {0}"
                                                + " AND retired_at IS NULL",
                                        DSL.val(walletId));
                        DSL.using(config)
                                .execute(
                                        "INSERT INTO handle (handle, wallet_id) VALUES ({0}, {1})",
                                        DSL.val(newHandle), DSL.val(walletId));
                    });
        }
    }

    /**
     * Moves every Funding of the Wallet back in time, as {@code wallet_migrator} ({@code
     * wallet_app} may not change {@code created_at}): money that is held but outside the Limit
     * Window, without waiting a day.
     */
    public static void ageFundings(UUID walletId, java.time.Duration by) {
        try (CloseableDSLContext migrator =
                DSL.using(
                        ServicePostgres.jdbcUrl("wallet"), "wallet_migrator", "wallet_migrator")) {
            migrator.execute(
                    "UPDATE funding SET created_at = created_at - {0}::interval,"
                            + " settled_at = settled_at - {0}::interval WHERE wallet_id = {1}",
                    DSL.val(by.toSeconds() + " seconds"), DSL.val(walletId));
        }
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
