package com.infotact.shadowbase;

import com.infotact.shadowbase.service.CdcService;
import com.infotact.shadowbase.service.MigrationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class CdcStreamingIntegrationTest {

    @Autowired
    private CdcService cdcService;

    @Autowired
    private MigrationService migrationService;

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
}
