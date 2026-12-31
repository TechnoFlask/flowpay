package io.github.technoflask.flowpay.wallet.persistence;

import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.EXPECTED;
import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.INVARIANT_BREACH;
import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.VALIDATION_GAP;
import static java.util.Map.entry;

import io.github.technoflask.flowpay.platform.constraints.ConstraintCategory;
import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * wallet-service's constraint registry (ADR-0007), for every table, as listed in {@code
 * docs/schema.md}. M2's Validation gaps are the CHECKs on amounts, currencies and Handles that Java
 * validates first.
 *
 * <p>{@code limit_tier} has no category in the schema doc: only migrations write it, so a bad row
 * fails the migration. Registered as breaches, since the app writing it at all would be one.
 *
 * <p>Breaches are listed although they are the default, so a test can check that every constraint
 * in the schema has been given a category on purpose.
 */
@Configuration(proxyBeanMethods = false)
public class WalletConstraints {

    static final Map<String, ConstraintCategory> CATEGORIES =
            Map.ofEntries(
                    // Never raised: the inserts use ON CONFLICT (customer_id) / (handle) on them.
                    entry("uq_wallet_customer", EXPECTED),
                    entry("pk_handle", EXPECTED),
                    // Never raised: the platform Inbox uses ON CONFLICT DO NOTHING on it.
                    entry("pk_inbox", EXPECTED),
                    entry("pk_wallet", INVARIANT_BREACH),
                    entry("pk_outbox", INVARIANT_BREACH),
                    entry("ck_handle_format", INVARIANT_BREACH),
                    entry("ck_outbox_event_version", INVARIANT_BREACH),
                    entry("ck_outbox_spec_version", INVARIANT_BREACH),
                    entry("fk_handle_wallet", INVARIANT_BREACH),
                    entry("uq_handle_current_wallet", INVARIANT_BREACH),
                    // M2 (V3)
                    entry("pk_idempotency_key", EXPECTED),
                    entry("uq_ledger_discrepancy_open", EXPECTED),
                    entry("ck_transfer_amount_positive", VALIDATION_GAP),
                    entry("ck_funding_amount_positive", VALIDATION_GAP),
                    entry("ck_transfer_amount_scale", VALIDATION_GAP),
                    entry("ck_funding_amount_scale", VALIDATION_GAP),
                    entry("ck_posting_amount_scale", VALIDATION_GAP),
                    entry("ck_transfer_currency", VALIDATION_GAP),
                    entry("ck_funding_currency", VALIDATION_GAP),
                    entry("ck_transfer_not_self", VALIDATION_GAP),
                    entry("ck_transfer_note", VALIDATION_GAP),
                    entry("ck_idempotency_key_length", VALIDATION_GAP),
                    entry("ck_wallet_status", INVARIANT_BREACH),
                    entry("fk_wallet_limit_tier", INVARIANT_BREACH),
                    entry("pk_limit_tier", INVARIANT_BREACH),
                    entry("ck_limit_tier_name", INVARIANT_BREACH),
                    entry("ck_limit_tier_currency", INVARIANT_BREACH),
                    entry("ck_limit_tier_positive", INVARIANT_BREACH),
                    entry("ck_limit_tier_scale", INVARIANT_BREACH),
                    entry("ck_limit_tier_order", INVARIANT_BREACH),
                    entry("ck_limit_tier_window", INVARIANT_BREACH),
                    entry("pk_ledger_account", INVARIANT_BREACH),
                    entry("ck_ledger_account_kind", INVARIANT_BREACH),
                    entry("ck_ledger_account_owner", INVARIANT_BREACH),
                    entry("ck_ledger_account_currency", INVARIANT_BREACH),
                    entry("ck_ledger_account_balance_scale", INVARIANT_BREACH),
                    entry("ck_ledger_account_non_negative", INVARIANT_BREACH),
                    entry("uq_ledger_account_id_currency", INVARIANT_BREACH),
                    entry("fk_ledger_account_wallet", INVARIANT_BREACH),
                    entry("uq_ledger_account_main_balance", INVARIANT_BREACH),
                    entry("uq_ledger_account_disputed", INVARIANT_BREACH),
                    entry("uq_ledger_account_system", INVARIANT_BREACH),
                    entry("pk_journal_entry", INVARIANT_BREACH),
                    entry("pk_posting", INVARIANT_BREACH),
                    entry("ck_posting_amount_non_zero", INVARIANT_BREACH),
                    entry("fk_posting_journal_entry", INVARIANT_BREACH),
                    entry("fk_posting_ledger_account", INVARIANT_BREACH),
                    entry("trg_posting_balanced", INVARIANT_BREACH),
                    entry("trg_journal_entry_has_postings", INVARIANT_BREACH),
                    entry("pk_funding", INVARIANT_BREACH),
                    entry("ck_funding_status", INVARIANT_BREACH),
                    entry("ck_funding_decline_reason", INVARIANT_BREACH),
                    entry("ck_funding_outcome", INVARIANT_BREACH),
                    entry("ck_funding_limit_value", INVARIANT_BREACH),
                    entry("uq_funding_journal_entry", INVARIANT_BREACH),
                    entry("fk_funding_wallet", INVARIANT_BREACH),
                    entry("fk_funding_journal_entry", INVARIANT_BREACH),
                    entry("pk_transfer", INVARIANT_BREACH),
                    entry("ck_transfer_status", INVARIANT_BREACH),
                    entry("ck_transfer_decline_reason", INVARIANT_BREACH),
                    entry("ck_transfer_outcome", INVARIANT_BREACH),
                    entry("ck_transfer_limit_value", INVARIANT_BREACH),
                    entry("uq_transfer_journal_entry", INVARIANT_BREACH),
                    entry("fk_transfer_sender_wallet", INVARIANT_BREACH),
                    entry("fk_transfer_recipient_wallet", INVARIANT_BREACH),
                    entry("fk_transfer_sender_handle", INVARIANT_BREACH),
                    entry("fk_transfer_recipient_handle", INVARIANT_BREACH),
                    entry("fk_transfer_journal_entry", INVARIANT_BREACH),
                    entry("ck_idempotency_key_request_hash", INVARIANT_BREACH),
                    entry("ck_idempotency_key_response_status", INVARIANT_BREACH),
                    entry("ck_idempotency_key_expiry", INVARIANT_BREACH),
                    entry("ck_idempotency_key_response", INVARIANT_BREACH),
                    entry("pk_ledger_discrepancy", INVARIANT_BREACH),
                    entry("ck_ledger_discrepancy_kind", INVARIANT_BREACH),
                    entry("ck_ledger_discrepancy_subject", INVARIANT_BREACH),
                    entry("ck_ledger_discrepancy_resolution", INVARIANT_BREACH),
                    entry("fk_ledger_discrepancy_ledger_account", INVARIANT_BREACH),
                    entry("fk_ledger_discrepancy_journal_entry", INVARIANT_BREACH),
                    // M3 (V4)
                    entry("ck_limit_tier_funding_positive", INVARIANT_BREACH),
                    entry("ck_limit_tier_funding_scale", INVARIANT_BREACH),
                    entry("ck_limit_tier_funding_order", INVARIANT_BREACH),
                    entry("ck_funding_settled_at", INVARIANT_BREACH),
                    // M3 (V6)
                    entry("ck_dispute_hold_dispute_id", VALIDATION_GAP),
                    entry("ck_dispute_hold_currency", VALIDATION_GAP),
                    entry("ck_dispute_hold_amount_scale", VALIDATION_GAP),
                    entry("ck_dispute_hold_disputed_positive", VALIDATION_GAP),
                    entry("pk_dispute_hold", INVARIANT_BREACH),
                    entry("ck_dispute_hold_held_range", INVARIANT_BREACH),
                    entry("ck_dispute_hold_status", INVARIANT_BREACH),
                    entry("ck_dispute_hold_hold_entry", INVARIANT_BREACH),
                    entry("ck_dispute_hold_resolution", INVARIANT_BREACH),
                    entry("uq_dispute_hold_hold_entry", INVARIANT_BREACH),
                    entry("uq_dispute_hold_resolution_entry", INVARIANT_BREACH),
                    entry("uq_funding_id_wallet_currency", INVARIANT_BREACH),
                    entry("fk_dispute_hold_funding", INVARIANT_BREACH),
                    entry("fk_dispute_hold_wallet", INVARIANT_BREACH),
                    entry("fk_dispute_hold_hold_entry", INVARIANT_BREACH),
                    entry("fk_dispute_hold_resolution_entry", INVARIANT_BREACH),
                    // V8
                    entry("uq_dispute_hold_funding", INVARIANT_BREACH),
                    entry("uq_wallet_id_customer", INVARIANT_BREACH),
                    entry("fk_transfer_sender_customer", INVARIANT_BREACH),
                    entry("fk_transfer_recipient_customer", INVARIANT_BREACH),
                    // V9
                    entry("pk_contact", INVARIANT_BREACH),
                    entry("fk_contact_wallet", INVARIANT_BREACH),
                    entry("ck_contact_handle_format", INVARIANT_BREACH),
                    entry("ck_contact_name", INVARIANT_BREACH));

    @Bean
    ConstraintRegistry constraintRegistry() {
        return ConstraintRegistry.of(CATEGORIES);
    }
}
