package com.infotact.shadowbase;

import com.infotact.shadowbase.dto.MigrationApplyRequest;
import com.infotact.shadowbase.dto.MigrationApplyResponse;
import com.infotact.shadowbase.entity.MigrationRecord;
import com.infotact.shadowbase.entity.SandboxSession;
import com.infotact.shadowbase.repository.MigrationRecordRepository;
import com.infotact.shadowbase.repository.SandboxSessionRepository;
import com.infotact.shadowbase.service.ContainerService;
import com.infotact.shadowbase.service.MigrationService;
import com.infotact.shadowbase.service.SqlAnalysisService;
import com.infotact.shadowbase.service.SqlExceptionAnalyzer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "shadowbase.kafka.replay.auto-startup=false")
class MigrationServiceExecutionTest {

    private static final String TEST_SHADOW_URL = "jdbc:h2:mem:shadow_exec_test;MODE=MySQL;DB_CLOSE_DELAY=-1";

    @Autowired
    private MigrationRecordRepository migrationRecordRepository;

    @Autowired
    private SandboxSessionRepository sessionRepository;

    @Autowired
    private SqlAnalysisService sqlAnalysisService;

    @Autowired
    private SqlExceptionAnalyzer sqlExceptionAnalyzer;

    private SandboxSession savedSession;
    private MigrationService migrationService;
    private MigrationService idleMigrationService;

    @BeforeEach
    void setUp() throws Exception {
        migrationRecordRepository.deleteAll();
        savedSession = sessionRepository.save(SandboxSession.builder()
                .sessionName("Day25-DDL-Execution-Test")
                .status("RUNNING")
                .mappedPort(59998)
                .build());

        try (Connection conn = DriverManager.getConnection(TEST_SHADOW_URL, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("DROP TABLE IF EXISTS customers");
            stmt.execute("DROP TABLE IF EXISTS migration_record");
            stmt.execute("CREATE TABLE customers (id INT PRIMARY KEY, first_name VARCHAR(50), last_name VARCHAR(50), email VARCHAR(100))");
        }

        ContainerService activeStub = new ContainerService(sessionRepository) {
            @Override
            public String getJdbcUrl() {
                return TEST_SHADOW_URL;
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
                return savedSession.getId();
            }

            @Override
            public Integer getMappedPort() {
                return 59998;
            }
        };

        ContainerService idleStub = new ContainerService(sessionRepository) {
            @Override
            public String getJdbcUrl() {
                return null;
            }
        };

        migrationService = new MigrationService(activeStub, migrationRecordRepository, sqlAnalysisService, sqlExceptionAnalyzer);
        idleMigrationService = new MigrationService(idleStub, migrationRecordRepository, sqlAnalysisService, sqlExceptionAnalyzer);
    }

    @Test
    @DisplayName("Apply multi-statement DDL to active shadow container and persist timing audit")
    void testApplyMultiStatementDdlToShadowContainer() throws Exception {
        String ddlScript = """
                -- Safe Additive Migration + Index
                ALTER TABLE customers ADD COLUMN phone_number VARCHAR(20) NULL;
                CREATE INDEX idx_customers_email ON customers(email);
                """;

        MigrationApplyResponse response = migrationService.applyMigration(
                MigrationApplyRequest.builder()
                        .sessionId(savedSession.getId())
                        .sql(ddlScript)
                        .build()
        );

        assertEquals("APPLIED", response.getStatus());
        assertNotNull(response.getMigrationId());
        assertEquals(savedSession.getId(), response.getSessionId());
        assertEquals(2, response.getStatementsExecuted());
        assertEquals(59998, response.getTargetPort());
        assertTrue(response.getExecutionTimeMs() >= 0);

        List<MigrationRecord> history = migrationService.getHistory(savedSession.getId());
        assertEquals(1, history.size());
        assertEquals("APPLIED", history.get(0).getStatus());
        assertEquals(2, history.get(0).getStatementsExecuted());
        assertEquals(59998, history.get(0).getTargetPort());
        assertNotNull(history.get(0).getChecksum());
        assertEquals(64, history.get(0).getChecksum().length());

        // Verify the DDL actually mutated the target shadow schema and logged into MySQL-mode migration_record
        try (Connection conn = DriverManager.getConnection(TEST_SHADOW_URL, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("INSERT INTO customers (id, first_name, last_name, email, phone_number) " +
                    "VALUES (1, 'Riya', 'Verma', 'riya@example.com', '+91-9876543210')");

            try (ResultSet rs = stmt.executeQuery(
                    "SELECT session_id, status, statements_executed, target_port, checksum FROM migration_record")) {
                assertTrue(rs.next());
                assertEquals(savedSession.getId(), rs.getLong("session_id"));
                assertEquals("APPLIED", rs.getString("status"));
                assertEquals(2, rs.getInt("statements_executed"));
                assertEquals(59998, rs.getInt("target_port"));
                assertEquals(history.get(0).getChecksum(), rs.getString("checksum"));
            }
        }
    }

    @Test
    @DisplayName("Record FAILED status and SQL diagnostic when DDL targets missing column")
    void testApplyInvalidDdlRecordsFailureAndErrorMessage() throws Exception {
        MigrationApplyResponse response = migrationService.applyMigration(
                MigrationApplyRequest.builder()
                        .sessionId(savedSession.getId())
                        .sql("ALTER TABLE customers DROP COLUMN nonexistent_column;")
                        .build()
        );

        assertEquals("FAILED", response.getStatus());
        assertEquals(0, response.getStatementsExecuted());
        assertNotNull(response.getErrorMessage());
        assertFalse(response.getErrorMessage().isBlank());
        assertFalse(response.getWarnings().isEmpty());

        List<MigrationRecord> history = migrationService.getHistory(savedSession.getId());
        assertEquals(1, history.size());
        assertEquals("FAILED", history.get(0).getStatus());

        try (Connection conn = DriverManager.getConnection(TEST_SHADOW_URL, "sa", "");
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT status, error_message FROM migration_record")) {
            assertTrue(rs.next());
            assertEquals("FAILED", rs.getString("status"));
            assertNotNull(rs.getString("error_message"));
        }
    }

    @Test
    @DisplayName("Fetch global migration audit history newest-first across sessions")
    void testGlobalHistoryAcrossMultipleSessions() {
        migrationService.applyMigration(
                MigrationApplyRequest.builder()
                        .sessionId(101L)
                        .sql("ALTER TABLE customers ADD COLUMN tier VARCHAR(20);")
                        .build()
        );
        migrationService.applyMigration(
                MigrationApplyRequest.builder()
                        .sessionId(202L)
                        .sql("ALTER TABLE customers ADD COLUMN loyalty_pts INT DEFAULT 0;")
                        .build()
        );

        List<MigrationRecord> allRuns = migrationService.getAllHistory();
        assertEquals(2, allRuns.size());
        assertEquals(202L, allRuns.get(0).getSessionId());
        assertEquals(101L, allRuns.get(1).getSessionId());
    }

    @Test
    @DisplayName("Reject empty SQL and idle sandbox requests cleanly")
    void testRejectEmptySqlAndIdleContainer() {
        MigrationApplyResponse emptyRes = migrationService.applyMigration(
                MigrationApplyRequest.builder().sessionId(savedSession.getId()).sql("   ").build()
        );
        assertEquals("FAILED", emptyRes.getStatus());
        assertEquals(0, emptyRes.getStatementsExecuted());
        assertTrue(emptyRes.getErrorMessage().contains("cannot be empty"));

        MigrationApplyResponse idleRes = idleMigrationService.applyMigration(
                MigrationApplyRequest.builder().sessionId(1L).sql("ALTER TABLE customers ADD COLUMN x INT;").build()
        );
        assertEquals("FAILED", idleRes.getStatus());
        assertTrue(idleRes.getErrorMessage().contains("No active MySQL sandbox container"));
    }
}
