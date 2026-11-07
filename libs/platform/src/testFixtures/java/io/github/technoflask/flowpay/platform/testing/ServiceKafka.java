package io.github.technoflask.flowpay.platform.testing;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.errors.TopicExistsException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.kafka.KafkaContainer;

/**
 * One Kafka per test JVM, set up like {@code infra/compose.yaml}'s: no auto-created topics, and
 * every topic in {@code infra/kafka/topics.txt} created with 3 partitions.
 *
 * <p>It sits on {@link ServicePostgres#NETWORK}, where other containers (Kafka Connect) reach it at
 * {@link #INTERNAL_BOOTSTRAP_SERVERS}.
 */
public final class ServiceKafka {

    public static final String INTERNAL_BOOTSTRAP_SERVERS = "kafka:19092";

    private static final KafkaContainer KAFKA = start();

    private ServiceKafka() {}

    /** Points the service's Kafka clients at the container. */
    public static void register(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    /** The bootstrap servers, from the host. */
    public static String bootstrapServers() {
        return KAFKA.getBootstrapServers();
    }

    /** Creates topics a test needs beyond {@code topics.txt}; existing ones are left alone. */
    public static void createTopics(String... topics) {
        createTopics(List.of(topics));
    }

    private static KafkaContainer start() {
        // Keep in step with infra/compose.yaml.
        KafkaContainer kafka =
                new KafkaContainer("apache/kafka-native:4.3.1")
                        .withNetwork(ServicePostgres.NETWORK)
                        .withListener(INTERNAL_BOOTSTRAP_SERVERS)
                        .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");
        kafka.start();
        try {
            createTopics(
                    Files.readAllLines(
                                    ServicePostgres.infraDir().resolve("kafka/topics.txt"), UTF_8)
                            .stream()
                            .map(String::strip)
                            .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                            .toList(),
                    kafka.getBootstrapServers());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return kafka;
    }

    private static void createTopics(List<String> topics) {
        createTopics(topics, KAFKA.getBootstrapServers());
    }

    private static void createTopics(List<String> topics, String bootstrapServers) {
        List<NewTopic> newTopics = new ArrayList<>();
        for (String topic : topics) {
            newTopics.add(new NewTopic(topic, 3, (short) 1));
        }
        try (Admin admin =
                Admin.create(
                        Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers))) {
            for (var result : admin.createTopics(newTopics).values().values()) {
                try {
                    result.get();
                } catch (ExecutionException e) {
                    if (!(e.getCause() instanceof TopicExistsException)) {
                        throw new IllegalStateException(e.getCause());
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
