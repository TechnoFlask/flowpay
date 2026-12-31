package io.github.technoflask.flowpay.wallet.contact.usecase;

import io.github.technoflask.flowpay.wallet.contact.persistence.ContactRepository;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import io.github.technoflask.flowpay.wallet.wallet.protocol.FindWallet;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Takes the caller's name for a Handle away. Fine if it has none. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ForgetHandle {

    private final FindWallet wallets;
    private final ContactRepository contacts;

    /**
     * @throws io.github.technoflask.flowpay.wallet.wallet.protocol.WalletNotProvisionedException if
     *     the caller has no Wallet yet
     */
    @Transactional
    public void forget(UUID customerId, Handle handle) {
        contacts.delete(wallets.provisionedFor(customerId).id(), handle);
    }
}
