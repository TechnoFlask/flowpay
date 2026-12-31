-- What a Customer calls the people they pay: a name of their own for a Handle. Private to them.

CREATE TABLE contact (
    wallet_id uuid NOT NULL,
    -- No foreign key to handle: naming one that doesn't exist must work like any other, or this
    -- would tell a Customer which Handles are real.
    handle    text NOT NULL,
    name      text NOT NULL,
    CONSTRAINT pk_contact PRIMARY KEY (wallet_id, handle),
    CONSTRAINT fk_contact_wallet FOREIGN KEY (wallet_id) REFERENCES wallet (id),
    CONSTRAINT ck_contact_handle_format CHECK (handle ~ '^[a-z0-9.]{3,32}@flowpay$'),
    CONSTRAINT ck_contact_name CHECK (
        char_length(name) BETWEEN 1 AND 40 AND name = btrim(name)
        AND name !~ '[\x01-\x1f\x7f-\x9f]')
);

GRANT SELECT, INSERT, DELETE ON contact TO wallet_app;
GRANT UPDATE (name) ON contact TO wallet_app;
