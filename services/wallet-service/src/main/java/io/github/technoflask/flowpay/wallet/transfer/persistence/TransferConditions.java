package io.github.technoflask.flowpay.wallet.transfer.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;

import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import org.jooq.Condition;
import org.jooq.impl.DSL;

/** Conditions on {@code transfer} that more than one query of this package needs. */
final class TransferConditions {

    /**
     * Inlined, not bound: {@code ix_transfer_recipient_completed} is partial ({@code WHERE status =
     * 'COMPLETED'}), and Postgres can only match a partial index to a literal it sees in the plan.
     */
    static final Condition COMPLETED =
            TRANSFER.STATUS.eq(DSL.inline(TransferStatus.COMPLETED.name()));

    private TransferConditions() {}
}
