package com.infotact.shadowbase;

import com.infotact.shadowbase.dto.MetricResponse;
import com.infotact.shadowbase.dto.MigrationApplyRequest;
import com.infotact.shadowbase.dto.MigrationApplyResponse;
import com.infotact.shadowbase.dto.SqlAnalysisResponse;
import com.infotact.shadowbase.entity.MigrationRecord;
import com.infotact.shadowbase.entity.ReplayErrorLog;
import com.infotact.shadowbase.entity.SandboxSession;
import com.infotact.shadowbase.repository.MetricSnapshotRepository;
import com.infotact.shadowbase.repository.MigrationRecordRepository;
import com.infotact.shadowbase.repository.ReplayErrorLogRepository;
import com.infotact.shadowbase.repository.SandboxSessionRepository;
import com.infotact.shadowbase.service.*;
import com.infotact.shadowbase.service.MigrationService.ValidatedMigrationExport;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "shadowbase.kafka.replay.auto-startup=false")
class EndToEndPipelineRegressionTest {

    private static final String E2E_SHADOW_URL = "jdbc:h2:mem:shadow_e2e_regression;MODE=MySQL;DB_CLOSE_DELAY=-1";

    @Autowired
    private CdcService cdcService;

    @Autowired
    private TrafficSimulationService trafficSimulationService;

    @Autowired
    private CdcEventDeserializer cdcEventDeserializer;

    @Autowired
    private DynamicSqlGeneratorService dynamicSqlGeneratorService;

    @Autowired
    private ReplayStreamService replayStreamService;

    @Autowired
    private MetricService metricService;

    @Autowired
    private SqlExceptionAnalyzer sqlExceptionAnalyzer;

    @Autowired
    private SqlAnalysisService injectedSqlAnalysisService;

    @Autowired
    private SandboxSessionRepository sessionRepository;

    @Autowired
    private MetricSnapshotRepository metricSnapshotRepository;

    @Autowired
    private ReplayErrorLogRepository replayErrorLogRepository;

    @Autowired
    private MigrationRecordRepository migrationRecordRepository;

    private SandboxSession session;
    private CdcReplayConsumer cdcReplayConsumer;
    private MigrationService migrationService;
    private SqlAnalysisService liveAnalysisService;

    @BeforeEach
    void setUp() throws Exception {
        replayErrorLogRepository.deleteAll();
        metricSnapshotRepository.deleteAll();
        migrationRecordRepository.deleteAll();
        sessionRepository.deleteAll();

        session = sessionRepository.save(SandboxSession.builder()
                .sessionName("Day29-E2E-Regression-Session")
                .status("RUNNING")
                .containerId("e2e-shadow-cid")
                .mappedPort(58089)
                .build());

        try (Connection conn = DriverManager.getConnection(E2E_SHADOW_URL, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("DROP TABLE IF EXISTS orders");
            stmt.execute("DROP TABLE IF EXISTS customers");
            stmt.execute("DROP TABLE IF EXISTS migration_record");
            stmt.execute("""
                    CREATE TABLE customers (
                        id INT PRIMARY KEY,
                        first_name VARCHAR(50) NOT NULL,
                        last_name VARCHAR(50) NOT NULL,
                        email VARCHAR(100) NOT NULL
                    )
                    """);
            stmt.execute("""
                    CREATE TABLE migration_record (
                        id BIGINT AUTO_INCREMENT PRIMARY KEY,
                        session_id BIGINT NOT NULL,
                        raw_sql TEXT NOT NULL,
                        status VARCHAR(30) NOT NULL,
                        execution_time_ms INT,
                        statements_executed INT,
                        target_port INT,
                        checksum VARCHAR(64),
                        error_message TEXT,
                        applied_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                    )
                    """);
        }

        ContainerService shadowStub = new ContainerService(sessionRepository) {
            @Override
            public String getJdbcUrl() {
                return E2E_SHADOW_URL;
            }

            @Override
            public String getUsername() {
                return "sa";
            }

            @Override
            public String getPassword() {
                return "";
            }

            @Override
            public Long getCurrentSessionId() {
                return session.getId();
            }

            @Override
            public Integer getMappedPort() {
                return 58089;
            }
        };

        ShadowReplayExecutorService replayExecutor = new ShadowReplayExecutorService(
                shadowStub, metricService, replayStreamService, sqlExceptionAnalyzer, replayErrorLogRepository
        );
        cdcReplayConsumer = new CdcReplayConsumer(
                cdcEventDeserializer, dynamicSqlGeneratorService, replayStreamService, replayExecutor
        );
        liveAnalysisService = new SqlAnalysisService(cdcReplayConsumer);
        migrationService = new MigrationService(
                shadowStub, migrationRecordRepository, injectedSqlAnalysisService, sqlExceptionAnalyzer
        );
    }

    @Test
    @DisplayName("Full E2E Pipeline Regression: Mock Seed -> Debezium CDC -> Kafka Consumer -> Shadow Replay -> AST Collision -> Breaking DDL -> SQL Error Capture & Export")
    void testCompleteCdcAndBreakingMigrationRegression() throws Exception {
        // 1. Validate Debezium connector definition and Mock MySQL seed SQL
        String connectorJson = cdcService.getConnectorConfigJson();
        assertTrue(connectorJson.contains("io.debezium.connector.mysql.MySqlConnector"));
        ClassPathResource seedResource = new ClassPathResource("db/mock_traffic_seed.sql");
        String seedSql = new String(seedResource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(2, trafficSimulationService.parseSqlStatements(seedSql).size());

        // 2. Replay healthy INSERT + UPDATE Debezium CDC events through Kafka consumer onto Shadow DB
        String insertPayload = """
                {
                  "payload": {
                    "op": "c",
                    "source": { "table": "customers" },
                    "after": { "id": 101, "first_name": "Meera", "last_name": "Joshi", "email": "meera@example.com" }
                  }
                }
                """;
        String updatePayload = """
                {
                  "payload": {
                    "op": "u",
                    "source": { "table": "customers" },
                    "before": { "id": 101, "first_name": "Meera", "last_name": "Joshi", "email": "meera@example.com" },
                    "after": { "id": 101, "first_name": "Meera", "last_name": "Kapoor", "email": "meera.k@example.com" }
                  }
                }
                """;

        cdcReplayConsumer.consumeCustomerEvent(new ConsumerRecord<>(
                CdcReplayConsumer.CUSTOMERS_TOPIC, 0, 1L, "101", insertPayload));
        cdcReplayConsumer.consumeCustomerEvent(new ConsumerRecord<>(
                CdcReplayConsumer.CUSTOMERS_TOPIC, 0, 2L, "101", updatePayload));

        try (Connection conn = DriverManager.getConnection(E2E_SHADOW_URL, "sa", "");
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT last_name, email FROM customers WHERE id = 101")) {
            assertTrue(rs.next());
            assertEquals("Kapoor", rs.getString("last_name"));
            assertEquals("meera.k@example.com", rs.getString("email"));
        }

        MetricResponse healthyMetrics = metricService.getMetricsForSession(session.getId());
        assertEquals(2L, healthyMetrics.getTotalQueriesReplayed());
        assertEquals(0L, healthyMetrics.getTotalErrors());
        assertEquals(0.0, healthyMetrics.getErrorRatePercentage());

        // 3. Pre-flight AST analysis catches active CDC traffic collision on DROP COLUMN last_name
        String breakingDdl = "ALTER TABLE customers DROP COLUMN last_name;";
        SqlAnalysisResponse ast = liveAnalysisService.analyze(breakingDdl);
        assertTrue(ast.isValidSyntax());
        assertTrue(ast.isActiveTrafficAffected());
        assertEquals("CRITICAL", ast.getRiskLevel());
        assertTrue(ast.getWarnings().stream().anyMatch(w ->
                w.isActiveTraffic() && w.getTitle().contains("ACTIVE TRAFFIC COLLISION")));

        // 4. Apply breaking DDL to Shadow DB + verify migration_record audit & validated .sql export
        MigrationApplyResponse applyRes = migrationService.applyMigration(
                MigrationApplyRequest.builder().sessionId(session.getId()).sql(breakingDdl).build()
        );
        assertEquals("APPLIED", applyRes.getStatus());
        assertEquals(1, applyRes.getStatementsExecuted());
        assertEquals(58089, applyRes.getTargetPort());

        List<MigrationRecord> auditHistory = migrationService.getAllHistory();
        assertEquals(1, auditHistory.size());
        assertEquals("APPLIED", auditHistory.get(0).getStatus());

        ValidatedMigrationExport exported = migrationService.exportRecordedMigration(auditHistory.get(0).getId());
        assertTrue(exported.filename().endsWith(".sql"));
        assertTrue(exported.content().contains("-- AST Risk Level      : CRITICAL"));
        assertTrue(exported.content().contains(breakingDdl));

        // 5. Replay another Debezium event still referencing dropped column -> intercept SQL error + bump error rate
        String postDropPayload = """
                {
                  "payload": {
                    "op": "c",
                    "source": { "table": "customers" },
                    "after": { "id": 102, "first_name": "Rohan", "last_name": "Mehta", "email": "rohan@example.com" }
                  }
                }
                """;
        cdcReplayConsumer.consumeCustomerEvent(new ConsumerRecord<>(
                CdcReplayConsumer.CUSTOMERS_TOPIC, 0, 3L, "102", postDropPayload));

        List<ReplayErrorLog> errors = replayErrorLogRepository.findBySessionIdOrderByIdDesc(session.getId());
        assertEquals(1, errors.size());
        assertEquals("customers", errors.get(0).getTargetTable());
        assertEquals("LAST_NAME", errors.get(0).getMissingColumn());
        assertEquals("42122", errors.get(0).getSqlErrorCode());

        MetricResponse postBreakMetrics = metricService.getMetricsForSession(session.getId());
        assertEquals(3L, postBreakMetrics.getTotalQueriesReplayed());
        assertEquals(1L, postBreakMetrics.getTotalErrors());
        assertEquals(33.33, postBreakMetrics.getErrorRatePercentage());
    }
}
