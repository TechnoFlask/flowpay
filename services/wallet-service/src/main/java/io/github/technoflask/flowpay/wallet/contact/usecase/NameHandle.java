package io.github.technoflask.flowpay.wallet.contact.usecase;

import io.github.technoflask.flowpay.wallet.contact.domain.Contact;
import io.github.technoflask.flowpay.wallet.contact.persistence.ContactRepository;
import io.github.technoflask.flowpay.wallet.contact.usecase.exception.TooManyContactsException;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.protocol.FindWallet;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Gives a Handle the caller's own name for it, in place of any earlier one. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class NameHandle {

    private final FindWallet wallets;
    private final ContactRepository contacts;

    /**
     * The app loads all Contacts at once, so there is an end to them. Two requests at the same
     * instant can pass it by one, which does no harm.
     */
    static final int MAX_CONTACTS = 500;

    /**
     * @throws io.github.technoflask.flowpay.wallet.wallet.protocol.WalletNotProvisionedException if
     *     the caller has no Wallet yet
     * @throws TooManyContactsException if this would be one Contact too many
     */
    @Transactional
    public void name(UUID customerId, Contact contact) {
        Wallet wallet = wallets.provisionedFor(customerId);
        if (contacts.countOthers(wallet.id(), contact.handle()) >= MAX_CONTACTS) {
            throw new TooManyContactsException();
        }
        contacts.save(wallet.id(), contact);
    }
}
