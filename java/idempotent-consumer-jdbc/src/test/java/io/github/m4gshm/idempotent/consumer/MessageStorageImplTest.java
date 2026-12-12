package io.github.m4gshm.idempotent.consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class MessageStorageImplTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine")
            .withDatabaseName("testdb")
            .withUsername("testuser")
            .withPassword("testpass");

    @DynamicPropertySource
    static void properties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("idempotent-consumer.create-table", () -> true);
        registry.add("idempotent-consumer.create-partition", () -> true);
    }

    @Autowired
    private MessageStorage messageStorage;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Message newMessage(String messageId, String subscriberId, OffsetDateTime timestamp) {
        return MessageImpl.builder()
                .messageID(messageId)
                .subscriberID(subscriberId)
                .timestamp(timestamp)
                .build();
    }

    private int countRows() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM input_messages", Integer.class);
    }

    @BeforeEach
    void cleanTable() {
        jdbcTemplate.update("DELETE FROM input_messages");
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class Config {
        @Bean
        Clock clock() {
            return Clock.fixed(OffsetDateTime.parse("2026-01-15T12:00:00Z").toInstant(), ZoneId.of("UTC"));
        }
    }

    @Test
    void storeUnique_success() {
        var msg = newMessage("msg-1", "sub-1", OffsetDateTime.parse("2026-01-15T10:00:00Z"));

        messageStorage.storeUnique(msg);

        assertEquals(1, countRows());
    }

    @Test
    void storeUnique_duplicate_throws() {
        var msg = newMessage("msg-1", "sub-1", OffsetDateTime.parse("2026-01-15T10:00:00Z"));
        messageStorage.storeUnique(msg);

        assertThrows(MessageAlreadyProcessedException.class,
                () -> messageStorage.storeUnique(msg));
        assertEquals(1, countRows());
    }

    @Test
    void storeUnique_different_subscriber_same_message_id() {
        var msg1 = newMessage("msg-1", "sub-1", OffsetDateTime.parse("2026-01-15T10:00:00Z"));
        var msg2 = newMessage("msg-1", "sub-2", OffsetDateTime.parse("2026-01-15T10:00:00Z"));

        messageStorage.storeUnique(msg1);
        messageStorage.storeUnique(msg2);

        assertEquals(2, countRows());
    }

    @Test
    void storeUnique_different_timestamp_same_key() {
        var msg1 = newMessage("msg-1", "sub-1", OffsetDateTime.parse("2026-01-15T10:00:00Z"));
        var msg2 = newMessage("msg-1", "sub-1", OffsetDateTime.parse("2026-01-15T11:00:00Z"));

        messageStorage.storeUnique(msg1);
        assertThrows(MessageAlreadyProcessedException.class,
                () -> messageStorage.storeUnique(msg2));
        assertEquals(1, countRows());
    }

    @Test
    void storeUnique_multiple_messages() {
        for (int i = 1; i <= 10; i++) {
            var msg = newMessage("msg-" + i, "sub-1", OffsetDateTime.parse("2026-01-15T10:00:00Z"));
            messageStorage.storeUnique(msg);
        }

        assertEquals(10, countRows());
    }
}
