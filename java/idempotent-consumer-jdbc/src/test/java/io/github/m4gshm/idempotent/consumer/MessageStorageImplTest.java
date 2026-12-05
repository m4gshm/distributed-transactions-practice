package io.github.m4gshm.idempotent.consumer;

import io.github.m4gshm.idempotent.consumer.storage.tables.InputMessages;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class MessageStorageImplTest extends MessageStorageIntegrationTestBase {

    @Autowired
    MessageStorage messageStorage;
    @Autowired
    DSLContext dsl;

    private static Message newMessage(String id) {
        return MessageImpl.builder()
                .messageID(id)
                .subscriberID("subscriber-1")
                .timestamp(OffsetDateTime.now())
                .build();
    }

    @Test
    void storesMessage() {
        var message = newMessage("message-1");
        assertDoesNotThrow(() -> messageStorage.storeUnique(message));
        long count = dsl.fetchCount(dsl.selectFrom(InputMessages.INPUT_MESSAGES)
                .where(InputMessages.INPUT_MESSAGES.ID.eq(message.getMessageID())));
        assertEquals(1L, count);
    }

    @Test
    void sameMessageIdForDifferentSubscribersIsStored() {
        messageStorage.storeUnique(newMessage("message-2"));
        var other = MessageImpl.builder()
                .messageID("message-2")
                .subscriberID("subscriber-2")
                .timestamp(OffsetDateTime.now())
                .build();
        assertDoesNotThrow(() -> messageStorage.storeUnique(other));
        long count = dsl.fetchCount(dsl.selectFrom(InputMessages.INPUT_MESSAGES)
                .where(InputMessages.INPUT_MESSAGES.ID.eq("message-2")));
        assertEquals(2L, count);
    }

    @Test
    void duplicateMessageThrowsAlreadyProcessedException() {
        var message = newMessage("message-3");
        messageStorage.storeUnique(message);
        assertThrows(MessageAlreadyProcessedException.class, () -> messageStorage.storeUnique(message));
    }

    @Test
    void createsMissingPartitionOnStore() {
        var future = OffsetDateTime.now().plusDays(90);
        var message = MessageImpl.builder()
                .messageID("message-4")
                .subscriberID("subscriber-1")
                .timestamp(future)
                .build();
        assertDoesNotThrow(() -> messageStorage.storeUnique(message));
        long count = dsl.fetchCount(dsl.selectFrom(InputMessages.INPUT_MESSAGES)
                .where(InputMessages.INPUT_MESSAGES.ID.eq("message-4")));
        assertEquals(1L, count);
    }
}
