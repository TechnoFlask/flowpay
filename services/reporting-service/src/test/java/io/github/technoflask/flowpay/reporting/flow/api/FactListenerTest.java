package io.github.technoflask.flowpay.reporting.flow.api;

import static io.github.technoflask.flowpay.reporting.jooq.Tables.FLOW_FACT;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.reporting.ServiceTest;
import io.github.technoflask.flowpay.reporting.jooq.tables.records.FlowFactRecord;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * What the two fact listeners' tests share (issue #67): events go from Kafka through the inbox to
 * the fact table. A test that checks what didn't happen ends on an event that is recorded, sent
 * last on the same key: one partition, so once it is in, everything sent before it was handled. The
 * day a fact lands on is the summary's to find, and {@code SummaryApiTest} checks it through that
 * read.
 */
abstract class FactListenerTest extends ServiceTest {

    static final Duration WITHIN = Duration.ofSeconds(20);

    @Autowired DSLContext dsl;

    FlowFactRecord awaitFact(UUID event) {
        return await().atMost(WITHIN)
                .until(
                        () -> dsl.fetchOptional(FLOW_FACT, FLOW_FACT.EVENT_ID.eq(event)),
                        Optional::isPresent)
                .orElseThrow();
    }
}
