package io.github.m4gshm.idempotent.consumer;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(properties = "idempotent-consumer.create-partition-on-input-message=false")
class MessageStorageImplNoPartitionTest extends MessageStorageIntegrationTestBase {

    @Autowired
    MessageStorage messageStorage;

    @Test
    void noPartitionErrorPropagatesWhenAutoCreateDisabled() {
        var future = OffsetDateTime.now().plusDays(90);
        var message = MessageImpl.builder()
                .messageID("message-no-partition")
                .subscriberID("subscriber-1")
                .timestamp(future)
                .build();
        assertThrows(Exception.class, () -> messageStorage.storeUnique(message));
    }
}
