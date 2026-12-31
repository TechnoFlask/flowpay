package io.github.technoflask.flowpay.wallet.contact.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.Tables.CONTACT;

import io.github.technoflask.flowpay.wallet.contact.domain.Contact;
import io.github.technoflask.flowpay.wallet.contact.domain.ContactName;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** Reads and writes {@code contact}. */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ContactRepository {

    private final DSLContext dsl;

    /** Every Contact of the Wallet, by Handle. */
    public List<Contact> ofWallet(UUID walletId) {
        return dsl.select(CONTACT.HANDLE, CONTACT.NAME)
                .from(CONTACT)
                .where(CONTACT.WALLET_ID.eq(walletId))
                .orderBy(CONTACT.HANDLE)
                .fetch(
                        row ->
                                new Contact(
                                        new Handle(row.get(CONTACT.HANDLE)),
                                        new ContactName(row.get(CONTACT.NAME))));
    }

    /** How many Contacts the Wallet has, not counting this Handle. */
    public int countOthers(UUID walletId, Handle handle) {
        return dsl.fetchCount(
                CONTACT, CONTACT.WALLET_ID.eq(walletId), CONTACT.HANDLE.ne(handle.value()));
    }

    /** Adds the Contact, or gives its Handle the new name. */
    public void save(UUID walletId, Contact contact) {
        dsl.insertInto(CONTACT)
                .set(CONTACT.WALLET_ID, walletId)
                .set(CONTACT.HANDLE, contact.handle().value())
                .set(CONTACT.NAME, contact.name().value())
                .onConflict(CONTACT.WALLET_ID, CONTACT.HANDLE)
                .doUpdate()
                .set(CONTACT.NAME, contact.name().value())
                .execute();
    }

    public void delete(UUID walletId, Handle handle) {
        dsl.deleteFrom(CONTACT)
                .where(CONTACT.WALLET_ID.eq(walletId))
                .and(CONTACT.HANDLE.eq(handle.value()))
                .execute();
    }
}
