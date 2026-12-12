package com.infotact.shadowbase;

import com.infotact.shadowbase.dto.CdcRowEvent;
import com.infotact.shadowbase.service.DynamicSqlGeneratorService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class DynamicSqlGeneratorServiceTest {

    private final DynamicSqlGeneratorService generator = new DynamicSqlGeneratorService();

    @Test
    @DisplayName("Generate INSERT INTO customers SQL from Debezium create event")
    void testGenerateInsertSql() {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("id", 101);
        after.put("first_name", "Aarav");
        after.put("last_name", "O'Reilly");
        after.put("email", "aarav@example.com");

        CdcRowEvent event = CdcRowEvent.builder()
                .topic("mockserver.sample_shop.customers")
                .table("customers")
                .operation("c")
                .afterFields(after)
                .build();

        Optional<String> sql = generator.generateSql(event);
        assertTrue(sql.isPresent());
        assertEquals(
                "INSERT INTO customers (id, first_name, last_name, email) VALUES (101, 'Aarav', 'O''Reilly', 'aarav@example.com');",
                sql.get()
        );
    }

    @Test
    @DisplayName("Generate UPDATE and DELETE SQL statements from CDC row events")
    void testGenerateUpdateAndDeleteSql() {
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("id", 5);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("id", 5);
        after.put("email", "updated@example.com");

        CdcRowEvent updateEvent = CdcRowEvent.builder()
                .table("customers")
                .operation("u")
                .beforeFields(before)
                .afterFields(after)
                .build();

        assertEquals(
                "UPDATE customers SET email = 'updated@example.com' WHERE id = 5;",
                generator.generateSql(updateEvent).orElseThrow()
        );

        CdcRowEvent deleteEvent = CdcRowEvent.builder()
                .table("customers")
                .operation("d")
                .beforeFields(before)
                .afterFields(Map.of())
                .build();

        assertEquals(
                "DELETE FROM customers WHERE id = 5;",
                generator.generateSql(deleteEvent).orElseThrow()
        );
    }

    @Test
    @DisplayName("Reject unsafe table identifiers cleanly")
    void testRejectUnsafeTableName() {
        CdcRowEvent unsafe = CdcRowEvent.builder()
                .table("customers; DROP TABLE users")
                .operation("c")
                .afterFields(Map.of("id", 1))
                .build();

        assertTrue(generator.generateSql(unsafe).isEmpty());
    }

    @Test
    @DisplayName("Convert Debezium ISO-8601 UTC/offset timestamps into MySQL 8.0 datetime format")
    void testNormalizeDebeziumIsoTimestamp() {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("id", 77);
        after.put("first_name", "Rohan");
        after.put("created_at", "2026-12-12T13:23:23Z");

        CdcRowEvent event = CdcRowEvent.builder()
                .table("customers")
                .operation("c")
                .afterFields(after)
                .build();

        String generated = generator.generateSql(event).orElseThrow();
        assertEquals(
                "INSERT INTO customers (id, first_name, created_at) VALUES (77, 'Rohan', '2026-12-12 13:23:23');",
                generated
        );
    }
}
