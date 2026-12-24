package io.github.technoflask.flowpay.platform.authz;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Who may do what with a Transfer (ADR-0010). */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class TransferPolicies {

    /**
     * Its sender may read it, whatever its outcome. Its recipient may read it only once it is
     * Completed: the recipient of a Declined Transfer is never told about it, so they are answered
     * exactly as a stranger is, as if it did not exist.
     */
    static Decision view(AuthzContext context) {
        TransferResource transfer = (TransferResource) context.resource();
        var caller = context.subject().customerId();
        if (caller.equals(transfer.senderCustomerId())) {
            return Decision.allow();
        }
        if (caller.equals(transfer.recipientCustomerId())) {
            return transfer.completed()
                    ? Decision.allow()
                    : Decision.conceal("TRANSFER_DECLINED_TO_RECIPIENT");
        }
        return Decision.conceal("NOT_A_TRANSFER_PARTY");
    }
}
