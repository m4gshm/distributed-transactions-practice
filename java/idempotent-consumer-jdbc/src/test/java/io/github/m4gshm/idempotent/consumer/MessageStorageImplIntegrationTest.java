package io.github.m4gshm.idempotent.consumer;

import io.github.m4gshm.idempotent.consumer.config.MessageStorageAutoConfiguration;
import io.github.m4gshm.idempotent.consumer.storage.tables.InputMessages;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import static io.github.m4gshm.idempotent.consumer.PartitionType.CURRENT;
import static io.github.m4gshm.idempotent.consumer.PartitionType.NEXT;
import static io.github.m4gshm.idempotent.consumer.storage.tables.InputMessages.INPUT_MESSAGES;
import static java.time.ZoneId.systemDefault;

@SpringBootTest(
        classes = {
                MessageStorageImplIntegrationTest.class,
                MessageStorageImplIntegrationTest.Config.class,
                MessageStorageAutoConfiguration.class,
        },
        properties = {
                "spring.liquibase.enabled=false",
                "spring.jooq.sql-dialect=POSTGRES",
        }
)
class MessageStorageImplIntegrationTest {

    private static final PostgreSQLContainer<?> postgres = initContainer();

    @org.springframework.beans.factory.annotation.Autowired
    private MessageStorageImpl messageStorage;

    @org.springframework.beans.factory.annotation.Autowired
    private MessageStorageMaintenanceService maintenanceService;

    private static PostgreSQLContainer<?> initContainer() {
        try {
            var container = new PostgreSQLContainer<>("postgres:16")
                    .withDatabaseName("test")
                    .withUsername("postgres")
                    .withPassword("postgres");
            container.start();
            return container;
        } catch (Exception e) {
            throw new RuntimeException("Failed to start PostgreSQL container", e);
        }
    }

    @org.junit.jupiter.api.BeforeEach
    void setup() {
        maintenanceService.createTable();
        maintenanceService.addPartition(CURRENT, OffsetDateTime.now(ZoneId.systemDefault()));
        maintenanceService.addPartition(NEXT, OffsetDateTime.now(ZoneId.systemDefault()));
    }

    @org.junit.jupiter.api.Test
    void storeUnique_success() {
        var message = MessageImpl.builder()
                .messageID("msg-1")
                .subscriberID("sub-1")
                .timestamp(OffsetDateTime.now(ZoneId.systemDefault()))
                .build();

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> messageStorage.storeUnique(message));
    }

    @org.junit.jupiter.api.Test
    void storeUnique_duplicate_throwsMessageAlreadyProcessedException() {
        var message = MessageImpl.builder()
                .messageID("dup-msg")
                .subscriberID("sub-dup")
                .timestamp(OffsetDateTime.now(ZoneId.systemDefault()))
                .build();

        messageStorage.storeUnique(message);

        var exception = org.junit.jupiter.api.Assertions.assertThrows(
                MessageAlreadyProcessedException.class,
                () -> messageStorage.storeUnique(message));

        org.junit.jupiter.api.Assertions.assertEquals("dup-msg", exception.getId());
    }

    @org.junit.jupiter.api.Test
    void storeUnique_sameIdDifferentSubscriber_success() {
        var message1 = MessageImpl.builder()
                .messageID("shared-id")
                .subscriberID("sub-1")
                .timestamp(OffsetDateTime.now(ZoneId.systemDefault()))
                .build();

        var message2 = MessageImpl.builder()
                .messageID("shared-id")
                .subscriberID("sub-2")
                .timestamp(OffsetDateTime.now(ZoneId.systemDefault()))
                .build();

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> messageStorage.storeUnique(message1));
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> messageStorage.storeUnique(message2));
    }

    @Configuration
    @EnableAutoConfiguration
    static class Config {

        @Bean
        javax.sql.DataSource dataSource() {
            var ds = new DriverManagerDataSource();
            ds.setUrl(postgres.getJdbcUrl());
            ds.setUsername(postgres.getUsername());
            ds.setPassword(postgres.getPassword());
            return ds;
        }

        @Bean
        PlatformTransactionManager transactionManager(javax.sql.DataSource ds) {
            return new DataSourceTransactionManager(ds);
        }

        @Bean
        DSLContext dsl(javax.sql.DataSource ds) {
            return DSL.using(ds, SQLDialect.POSTGRES);
        }

        @Bean
        @ConditionalOnMissingBean
        MessageStorageMaintenanceService messageStorageMaintenanceService(
                DSLContext dsl, PlatformTransactionManager transactionManager) {
            return new MessageStorageMaintenanceServiceImpl(
                    dsl,
                    new TransactionTemplate(transactionManager),
                    INPUT_MESSAGES,
                    "yyyy_MM_dd",
                    Clock.system(systemDefault()),
                    true,
                    true
            );
        }

        @Bean
        @ConditionalOnMissingBean
        MessageStorageImpl messageStorage(
                MessageStorageMaintenanceService maintenanceService,
                DSLContext dsl) {
            return new MessageStorageImpl(
                    maintenanceService,
                    dsl,
                    INPUT_MESSAGES,
                    Clock.system(systemDefault()),
                    true
            );
        }
    }
}
