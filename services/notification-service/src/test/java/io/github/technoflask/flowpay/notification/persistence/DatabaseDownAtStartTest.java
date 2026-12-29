package io.github.technoflask.flowpay.notification.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jooq.autoconfigure.JooqAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * A service that starts while Postgres is down must still write Postgres SQL once it is back. Left
 * to detect the dialect, Spring Boot asks the database once, at startup, and without an answer jOOQ
 * keeps a generic dialect whose writes Postgres refuses.
 */
class DatabaseDownAtStartTest {

    @Test
    void theDialectDoesNotDependOnTheDatabaseAnswering() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(
                        AutoConfigurations.of(
                                DataSourceAutoConfiguration.class, JooqAutoConfiguration.class))
                .withPropertyValues(
                        // Nothing listens on port 1.
                        "spring.datasource.url=jdbc:postgresql://localhost:1/notification",
                        "spring.datasource.hikari.connection-timeout=250")
                .run(
                        context ->
                                assertThat(context.getBean(DSLContext.class).dialect())
                                        .isEqualTo(SQLDialect.POSTGRES));
    }
}
