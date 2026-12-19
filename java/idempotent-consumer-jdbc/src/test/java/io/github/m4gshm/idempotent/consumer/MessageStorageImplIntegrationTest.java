package io.github.m4gshm.idempotent.consumer;

import io.github.m4gshm.idempotent.consumer.storage.tables.records.InputMessagesRecord;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

import static io.github.m4gshm.idempotent.consumer.storage.tables.InputMessages.INPUT_MESSAGES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration tests for {@link MessageStorageImpl} against a real PostgreSQL
 * started with testcontainers (podman). No mocks: the whole Spring context is
 * wired with the real auto-configurations of this module.
 */
@Testcontainers
@SpringBootTest(classes = MessageStorageImplIntegrationTest.Config.class)
class MessageStorageImplIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(DockerImageName.parse("postgres:16"))
            .withDatabaseName("idempotent_consumer_test")
            .withUsername("test")
            .withPassword("test");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    MessageStorage messageStorage;
    @Autowired
    DSLContext dsl;

    static final DateTimeFormatter PARTITION_SUFFIX_FORMAT = DateTimeFormatter.ofPattern("yyyy_MM_dd");

    static Message newMessage(OffsetDateTime timestamp) {
        return MessageImpl.builder()
                .messageID(UUID.randomUUID().toString())
                .subscriberID("integration-test-subscriber")
                .timestamp(timestamp)
                .build();
    }

    static OffsetDateTime todayAtNoon() {
        return LocalDate.now().atTime(12, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime();
    }

    static String partitionSuffix(OffsetDateTime timestamp) {
        return timestamp.toInstant().atZone(ZoneId.systemDefault()).toLocalDate().format(PARTITION_SUFFIX_FORMAT);
    }

    InputMessagesRecord storedRow(String messageId) {
        return dsl.fetchOne(INPUT_MESSAGES, INPUT_MESSAGES.ID.eq(messageId));
    }

    boolean partitionExists(String suffix) {
        return !dsl.fetch("select tablename from pg_tables where schemaname = 'public'"
                + " and tablename = 'input_messages_" + suffix + "'").isEmpty();
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class Config {
    }

    @Nested
    class StoreUniqueSuccessTests {

        @Test
        void storesNewMessageWithExpectedFields() {
            var today = LocalDate.now();
            var timestamp = todayAtNoon();
            var message = newMessage(timestamp);

            messageStorage.storeUnique(message);

            var row = storedRow(message.getMessageID());
            assertThat(row).isNotNull();
            assertThat(row.getSubscriberId()).isEqualTo(message.getSubscriberID());
            assertThat(row.getEventTimestamp().toInstant()).isEqualTo(timestamp.toInstant());
            assertThat(row.getCreatedAt()).isNotNull();
            assertThat(row.getPartitionId()).isEqualTo(today);
        }

        @Test
        void storesDifferentMessagesWithSameIdForDifferentSubscribers() {
            var timestamp = todayAtNoon();
            var messageID = UUID.randomUUID().toString();
            var first = MessageImpl.builder()
                    .messageID(messageID)
                    .subscriberID("subscriber-1")
                    .timestamp(timestamp)
                    .build();
            var second = MessageImpl.builder()
                    .messageID(messageID)
                    .subscriberID("subscriber-2")
                    .timestamp(timestamp)
                    .build();

            messageStorage.storeUnique(first);
            messageStorage.storeUnique(second);

            assertThat(dsl.fetchCount(INPUT_MESSAGES, INPUT_MESSAGES.ID.eq(messageID))).isEqualTo(2);
        }
    }

    @Nested
    class DuplicateMessageTests {

        @Test
        void secondStoreOfSameMessageThrowsMessageAlreadyProcessed() {
            var message = newMessage(todayAtNoon());

            messageStorage.storeUnique(message);

            assertThatThrownBy(() -> messageStorage.storeUnique(message))
                    .isInstanceOf(MessageAlreadyProcessedException.class)
                    .satisfies(e -> assertThat(((MessageAlreadyProcessedException) e).getId())
                            .isEqualTo(message.getMessageID()));
            assertThat(dsl.fetchCount(INPUT_MESSAGES, INPUT_MESSAGES.ID.eq(message.getMessageID()))).isEqualTo(1);
        }
    }

    @Nested
    class PartitionHandlingTests {

        @Test
        void storeIntoMissingPartitionCreatesItAndSucceeds() {
            var timestamp = todayAtNoon().plusDays(3);
            var message = newMessage(timestamp);

            // the partition for that date does not exist yet:
            // the insert must fail with "no partition of relation",
            // then MessageStorageImpl creates the partition and retries
            messageStorage.storeUnique(message);

            assertThat(partitionExists(partitionSuffix(timestamp))).isTrue();
            assertThat(storedRow(message.getMessageID())).isNotNull();
        }
    }

    @Nested
    @SpringBootTest(
            classes = MessageStorageImplIntegrationTest.Config.class,
            properties = "idempotent-consumer.create-partition-on-input-message=false")
    class PartitionNotCreatedOnStoreTests {

        @Test
        void storeIntoMissingPartitionFailsWithoutCreatingPartition() {
            var timestamp = todayAtNoon().plusDays(3);
            var message = newMessage(timestamp);

            assertThatThrownBy(() -> messageStorage.storeUnique(message))
                    .isInstanceOf(DataAccessException.class);
            assertThat(partitionExists(partitionSuffix(timestamp))).isFalse();
        }
    }
}