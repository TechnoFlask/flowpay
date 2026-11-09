package io.github.technoflask.flowpay.platform.testapp;

import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Builds the exceptions a service sees when Postgres rejects a write, without a database: a Spring
 * {@link DataIntegrityViolationException} (what Boot's jOOQ exception translator throws) wrapping
 * the driver's {@link PSQLException}. The message and detail carry a fake PAN, as real ones carry
 * row values, so tests can assert it never leaks.
 */
public final class PostgresErrors {

    public static final String LEAKED_VALUE = "ABCDE1234F";

    private PostgresErrors() {}

    public static DataIntegrityViolationException violation(
            String sqlState, String constraint, String table) {
        return new DataIntegrityViolationException(
                "jOOQ; SQL [insert into " + table + " values ('" + LEAKED_VALUE + "')]",
                psqlException(sqlState, constraint, table));
    }

    public static PSQLException psqlException(String sqlState, String constraint, String table) {
        StringBuilder fields = new StringBuilder();
        field(fields, 'S', "ERROR");
        field(fields, 'C', sqlState);
        field(fields, 'M', "duplicate key value violates unique constraint");
        field(fields, 'D', "Key (pan)=(" + LEAKED_VALUE + ") already exists.");
        field(fields, 't', table);
        field(fields, 'n', constraint);
        return new PSQLException(new ServerErrorMessage(fields.toString()));
    }

    private static void field(StringBuilder fields, char type, String value) {
        if (value != null) {
            fields.append(type).append(value).append('\0');
        }
    }
}
