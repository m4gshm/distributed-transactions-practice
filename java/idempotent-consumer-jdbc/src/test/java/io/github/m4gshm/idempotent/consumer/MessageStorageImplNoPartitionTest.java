package io.github.m4gshm.idempotent.consumer;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
@SpringBootTest(
        classes = MessageStorageTestApplication.class,
        properties = "idempotent-consumer.create-partition-on-input-message=false"
)
class MessageStorageImplNoPartitionTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired
    MessageStorage messageStorage;

    @Test
    void storeFailsWhenPartitionIsMissingAndCreationOnStoreIsDisabled() {
        var message = MessageImpl.builder()
                .messageID("msg-no-partition")
                .subscriberID("subscriber-1")
                .timestamp(OffsetDateTime.now().plusDays(1))
                .build();

        var exception = assertThrows(RuntimeException.class,
                () -> messageStorage.storeUnique(message));
        assertTrue(exception.getMessage().contains("no partition of relation"),
                "unexpected exception: " + exception.getMessage());
    }
}