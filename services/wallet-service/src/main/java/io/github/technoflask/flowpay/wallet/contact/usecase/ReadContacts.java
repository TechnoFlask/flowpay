package io.github.technoflask.flowpay.wallet.contact.usecase;

import io.github.technoflask.flowpay.wallet.contact.domain.Contact;
import io.github.technoflask.flowpay.wallet.contact.persistence.ContactRepository;
import io.github.technoflask.flowpay.wallet.wallet.protocol.FindWallet;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Every name the caller gave to a Handle. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReadContacts {

    private final FindWallet wallets;
    private final ContactRepository contacts;

    /**
     * @throws io.github.technoflask.flowpay.wallet.wallet.protocol.WalletNotProvisionedException if
     *     the caller has no Wallet yet
     */
    @Transactional(readOnly = true)
    public List<Contact> of(UUID customerId) {
        return contacts.ofWallet(wallets.provisionedFor(customerId).id());
    }
}
