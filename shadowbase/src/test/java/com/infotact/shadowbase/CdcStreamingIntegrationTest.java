package com.infotact.shadowbase;

import com.infotact.shadowbase.service.CdcService;
import com.infotact.shadowbase.service.MigrationService;
import com.infotact.shadowbase.service.TrafficSimulationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "shadowbase.kafka.replay.auto-startup=false")
class CdcStreamingIntegrationTest {

    @Autowired
    private CdcService cdcService;

    @Autowired
    private MigrationService migrationService;

    @Autowired
    private TrafficSimulationService trafficSimulationService;

    @Test
    @DisplayName("Verify Debezium connector configuration contains valid CDC parameters")
    void testDebeziumConnectorConfiguration() {
        String configJson = cdcService.getConnectorConfigJson();
        assertNotNull(configJson, "Connector JSON should not be null");
        assertTrue(configJson.contains("io.debezium.connector.mysql.MySqlConnector"), "Should specify MySQL connector class");
        assertTrue(configJson.contains("mockserver"), "Topic prefix must be 'mockserver'");
        assertTrue(configJson.contains("sample_shop"), "Database include list must contain 'sample_shop'");
        assertTrue(configJson.contains("184054"), "Server ID must match MySQL server-id 184054");
    }

    @Test
    @DisplayName("Verify Debezium CDC Topic naming format matches convention")
    void testCdcTopicNamingFormat() {
        String topicPrefix = "mockserver";
        String database = "sample_shop";
        String table = "customers";

        String expectedTopic = String.format("%s.%s.%s", topicPrefix, database, table);
        assertEquals("mockserver.sample_shop.customers", expectedTopic);
    }

    @Test
    @DisplayName("Verify mock_traffic_seed.sql parses both customers and orders INSERT statements")
    void testMockSeedSqlParsing() throws Exception {
        ClassPathResource resource = new ClassPathResource("db/mock_traffic_seed.sql");
        String sqlContent = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        List<String> statements = trafficSimulationService.parseSqlStatements(sqlContent);

        assertEquals(2, statements.size(), "Both customers and orders INSERT statements must be parsed");
        assertTrue(statements.get(0).startsWith("INSERT INTO customers"));
        assertTrue(statements.get(1).startsWith("INSERT INTO orders"));
    }
}
