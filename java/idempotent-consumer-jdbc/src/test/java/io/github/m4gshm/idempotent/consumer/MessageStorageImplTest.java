package io.github.m4gshm.idempotent.consumer;

import org.junit.jupiter.api.Test;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.OffsetDateTime;

import static io.github.m4gshm.idempotent.consumer.storage.tables.InputMessages.INPUT_MESSAGES;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Testcontainers
@SpringBootTest(classes = MessageStorageTestApplication.class)
class MessageStorageImplTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired
    MessageStorage messageStorage;
    @Autowired
    DSLContext dsl;

    private static Message message(String id) {
        return MessageImpl.builder()
                .messageID(id)
                .subscriberID("subscriber-1")
                .timestamp(OffsetDateTime.now().plusDays(1))
                .build();
    }

    @Test
    void storesNewMessage() {
        messageStorage.storeUnique(message("msg-1"));

        var row = dsl.fetchOne(INPUT_MESSAGES, INPUT_MESSAGES.ID.eq("msg-1"));
        assertNotNull(row, "message should be stored");
        assertEquals("subscriber-1", row.get(INPUT_MESSAGES.SUBSCRIBER_ID));
        assertNotNull(row.get(INPUT_MESSAGES.PARTITION_ID));
    }

    @Test
    void duplicateMessageIsRejected() {
        var message = message("msg-duplicate");
        messageStorage.storeUnique(message);

        assertThrows(MessageAlreadyProcessedException.class,
                () -> messageStorage.storeUnique(message));

        var count = dsl.fetchCount(INPUT_MESSAGES, INPUT_MESSAGES.ID.eq("msg-duplicate"));
        assertEquals(1, count);
    }
}