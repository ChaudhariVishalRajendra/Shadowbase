package com.infotact.shadowbase;

import com.infotact.shadowbase.dto.SqlAnalysisResponse;
import com.infotact.shadowbase.service.CdcEventDeserializer;
import com.infotact.shadowbase.service.CdcReplayConsumer;
import com.infotact.shadowbase.service.DynamicSqlGeneratorService;
import com.infotact.shadowbase.service.ReplayStreamService;
import com.infotact.shadowbase.service.SqlAnalysisService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SqlAnalysisServiceTest {

    private final SqlAnalysisService analysisService = new SqlAnalysisService();

    @Test
    @DisplayName("Detect NOT NULL addition without DEFAULT as WARNING")
    void testAddNotNullWithoutDefault() {
        SqlAnalysisResponse res = analysisService.analyze(
                "ALTER TABLE customers ADD COLUMN loyalty_code VARCHAR(20) NOT NULL;"
        );

        assertTrue(res.isValidSyntax());
        assertEquals("WARNING", res.getRiskLevel());
        assertEquals("ALTER_TABLE", res.getStatementType());
        assertEquals("customers", res.getTargetTable());
        assertTrue(res.getAffectedColumns().contains("loyalty_code"));
        assertFalse(res.getWarnings().isEmpty());
    }

    @Test
    @DisplayName("Detect unguarded UPDATE/DELETE without WHERE clause and TRUNCATE TABLE")
    void testUnguardedDmlAndTruncate() {
        SqlAnalysisResponse updateRes = analysisService.analyze("UPDATE customers SET first_name = 'Test';");
        assertTrue(updateRes.isValidSyntax());
        assertEquals("WARNING", updateRes.getRiskLevel());
        assertEquals("UPDATE", updateRes.getStatementType());

        SqlAnalysisResponse deleteRes = analysisService.analyze("DELETE FROM orders;");
        assertTrue(deleteRes.isValidSyntax());
        assertEquals("WARNING", deleteRes.getRiskLevel());
        assertEquals("DELETE", deleteRes.getStatementType());

        SqlAnalysisResponse truncateRes = analysisService.analyze("TRUNCATE TABLE customers;");
        assertTrue(truncateRes.isValidSyntax());
        assertEquals("CRITICAL", truncateRes.getRiskLevel());
        assertEquals("TRUNCATE_TABLE", truncateRes.getStatementType());
    }

    @Test
    @DisplayName("Extract indexed columns on CREATE INDEX with LOW risk")
    void testCreateIndexAst() {
        SqlAnalysisResponse res = analysisService.analyze(
                "CREATE INDEX idx_customers_email ON customers(email);"
        );

        assertTrue(res.isValidSyntax());
        assertEquals("LOW", res.getRiskLevel());
        assertEquals("CREATE_INDEX", res.getStatementType());
        assertEquals("customers", res.getTargetTable());
        assertTrue(res.getAffectedColumns().contains("email"));
        assertTrue(res.getWarnings().isEmpty());
    }

    @Test
    @DisplayName("Detect active CDC column traffic collision when dropping an actively replicated column")
    void testActiveTrafficColumnDropCollision() {
        CdcReplayConsumer consumer = new CdcReplayConsumer(
                new CdcEventDeserializer(),
                new DynamicSqlGeneratorService(),
                new ReplayStreamService(),
                null
        );
        String debeziumPayload = """
                {
                  "payload": {
                    "op": "c",
                    "source": { "table": "customers" },
                    "after": { "id": 101, "first_name": "Aarav", "last_name": "Sharma", "email": "aarav@example.com" }
                  }
                }
                """;
        consumer.consumeCustomerEvent(new ConsumerRecord<>(
                CdcReplayConsumer.CUSTOMERS_TOPIC, 0, 1L, "101", debeziumPayload
        ));

        SqlAnalysisService liveService = new SqlAnalysisService(consumer);
        SqlAnalysisResponse res = liveService.analyze("ALTER TABLE customers DROP COLUMN last_name;");

        assertTrue(res.isValidSyntax());
        assertTrue(res.isActiveTrafficAffected());
        assertEquals(1L, res.getActiveTrafficEventCount());
        assertEquals("CRITICAL", res.getRiskLevel());
        assertTrue(res.getWarnings().stream().anyMatch(w ->
                w.isActiveTraffic() && w.getTitle().contains("ACTIVE TRAFFIC COLLISION")
        ));
    }

    @Test
    @DisplayName("Keep inactive columns safe while flagging DROP TABLE during active CDC traffic")
    void testInactiveColumnSafeAndDropTableCollision() {
        CdcReplayConsumer consumer = new CdcReplayConsumer(
                new CdcEventDeserializer(),
                new DynamicSqlGeneratorService(),
                new ReplayStreamService(),
                null
        );
        String debeziumPayload = """
                {
                  "payload": {
                    "op": "u",
                    "source": { "table": "customers" },
                    "before": { "id": 102, "email": "old@example.com" },
                    "after": { "id": 102, "email": "new@example.com" }
                  }
                }
                """;
        consumer.consumeCustomerEvent(new ConsumerRecord<>(
                CdcReplayConsumer.CUSTOMERS_TOPIC, 0, 2L, "102", debeziumPayload
        ));

        SqlAnalysisService liveService = new SqlAnalysisService(consumer);

        SqlAnalysisResponse dropUnusedCol = liveService.analyze("ALTER TABLE customers DROP COLUMN phone_number;");
        assertFalse(dropUnusedCol.isActiveTrafficAffected());

        SqlAnalysisResponse renameUnusedCol = liveService.analyze("ALTER TABLE customers RENAME COLUMN phone_number TO contact_no;");
        assertFalse(renameUnusedCol.isActiveTrafficAffected());

        SqlAnalysisResponse dropActiveTable = liveService.analyze("DROP TABLE customers;");
        assertTrue(dropActiveTable.isActiveTrafficAffected());
        assertEquals("CRITICAL", dropActiveTable.getRiskLevel());
        assertTrue(dropActiveTable.getWarnings().stream().anyMatch(w ->
                w.isActiveTraffic() && w.getTitle().contains("ACTIVE TRAFFIC COLLISION: DROP_TABLE")
        ));
    }
}
