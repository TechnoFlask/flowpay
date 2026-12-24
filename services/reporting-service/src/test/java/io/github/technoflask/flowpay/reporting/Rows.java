package io.github.technoflask.flowpay.reporting;

import java.util.List;
import org.jooq.DSLContext;

/** Reads the whole schema, for tests that prove something never reached it. */
public final class Rows {

    private Rows() {}

    /** Every row of every table in the schema, as JSON text: whatever a later table adds. */
    public static String everyRowAsText(DSLContext dsl) {
        List<String> tables =
                dsl.fetch(
                                """
                                SELECT tablename FROM pg_tables
                                 WHERE schemaname = 'public' AND tablename <> 'flyway_schema_history'
                                """)
                        .getValues(0, String.class);
        StringBuilder rows = new StringBuilder();
        for (String table : tables) {
            dsl.fetch("SELECT row_to_json(t)::text FROM " + table + " t")
                    .getValues(0, String.class)
                    .forEach(rows::append);
        }
        return rows.toString();
    }
}
