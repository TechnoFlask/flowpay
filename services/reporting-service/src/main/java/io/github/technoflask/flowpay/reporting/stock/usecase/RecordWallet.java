package io.github.technoflask.flowpay.reporting.stock.usecase;

import io.github.technoflask.flowpay.reporting.stock.persistence.WalletRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Counts a provisioned Wallet. Runs in the event's inbox transaction, so a redelivered event never
 * reaches it; one that gets past the inbox anyway (its row purged, then the event replayed) still
 * adds no second row.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecordWallet {

    private final WalletRepository wallets;

    /** Logs the event id only (ADR-0014). */
    public void record(UUID eventId) {
        if (!wallets.insert(eventId)) {
            log.debug("Event {} already counted a Wallet; skipping", eventId);
            return;
        }
        log.info("Counted the Wallet of event {}", eventId);
    }
}
