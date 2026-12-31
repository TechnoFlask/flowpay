/**
 * What the ledger offers the other features: {@link
 * io.github.technoflask.flowpay.wallet.ledger.protocol.PostToLedger} (the locked posting protocol),
 * {@link io.github.technoflask.flowpay.wallet.ledger.protocol.ReadLedger} (balances and month
 * totals, for display) and {@link
 * io.github.technoflask.flowpay.wallet.ledger.protocol.OpenLedgerAccounts} (a new Wallet's
 * accounts). Only these classes use the ledger's persistence.
 */
@NullMarked
package io.github.technoflask.flowpay.wallet.ledger.protocol;

import org.jspecify.annotations.NullMarked;
