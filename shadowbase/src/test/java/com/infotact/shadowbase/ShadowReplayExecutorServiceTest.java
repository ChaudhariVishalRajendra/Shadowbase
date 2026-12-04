package com.infotact.shadowbase;

import com.infotact.shadowbase.dto.CdcRowEvent;
import com.infotact.shadowbase.dto.MetricResponse;
import com.infotact.shadowbase.entity.SandboxSession;
import com.infotact.shadowbase.repository.MetricSnapshotRepository;
import com.infotact.shadowbase.repository.SandboxSessionRepository;
import com.infotact.shadowbase.service.ContainerService;
import com.infotact.shadowbase.service.MetricService;
import com.infotact.shadowbase.service.ReplayStreamService;
import com.infotact.shadowbase.service.ShadowReplayExecutorService;
import com.infotact.shadowbase.service.SqlExceptionAnalyzer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "shadowbase.kafka.replay.auto-startup=false")
class ShadowReplayExecutorServiceTest {

    private static final String TEST_SHADOW_URL = "jdbc:h2:mem:shadow_replay_test;MODE=MySQL;DB_CLOSE_DELAY=-1";

    @Autowired
    private MetricSnapshotRepository metricSnapshotRepository;

    @Autowired
    private SandboxSessionRepository sessionRepository;

    @Autowired
    private MetricService metricService;

    @Autowired
    private ReplayStreamService replayStreamService;

    private SandboxSession savedSession;

    @BeforeEach
    void setUp() throws Exception {
        metricSnapshotRepository.deleteAll();
        savedSession = sessionRepository.save(SandboxSession.builder()
                .sessionName("Day19-JDBC-Replay-Test")
                .status("RUNNING")
                .mappedPort(59999)
                .build());

        try (Connection conn = DriverManager.getConnection(TEST_SHADOW_URL, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("DROP TABLE IF EXISTS customers");
            stmt.execute("CREATE TABLE customers (id INT PRIMARY KEY, first_name VARCHAR(50), last_name VARCHAR(50), email VARCHAR(100))");
        }
    }

    @Test
    @DisplayName("Execute valid INSERT via JDBC and detect SQLException error rate after DROP COLUMN")
    void testJdbcReplaySuccessAndFailureMetrics() throws Exception {
        ContainerService stubContainerService = new ContainerService(sessionRepository) {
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
        };

        ShadowReplayExecutorService executor = new ShadowReplayExecutorService(
                stubContainerService, metricService, replayStreamService, new SqlExceptionAnalyzer());

        CdcRowEvent event = CdcRowEvent.builder()
                .table("customers")
                .operation("c")
                .build();

        // 1. Valid INSERT should succeed -> 0% error rate
        ShadowReplayExecutorService.ReplayStatus status1 = executor.replay(
                event,
                "INSERT INTO customers (id, first_name, last_name, email) VALUES (1, 'Aarav', 'Sharma', 'aarav@example.com');"
        );
        assertEquals(ShadowReplayExecutorService.ReplayStatus.APPLIED, status1);

        MetricResponse afterFirst = metricService.getMetricsForSession(savedSession.getId());
        assertEquals(1L, afterFirst.getTotalQueriesReplayed());
        assertEquals(0L, afterFirst.getTotalErrors());
        assertEquals(0.0, afterFirst.getErrorRatePercentage());

        // 2. Simulate breaking schema migration: DROP COLUMN last_name
        try (Connection conn = DriverManager.getConnection(TEST_SHADOW_URL, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("ALTER TABLE customers DROP COLUMN last_name");
        }

        // 3. Subsequent INSERT referencing dropped column must fail -> 50% error rate
        ShadowReplayExecutorService.ReplayStatus status2 = executor.replay(
                event,
                "INSERT INTO customers (id, first_name, last_name, email) VALUES (2, 'Diya', 'Patel', 'diya@example.com');"
        );
        assertEquals(ShadowReplayExecutorService.ReplayStatus.FAILED, status2);

        MetricResponse afterSecond = metricService.getMetricsForSession(savedSession.getId());
        assertEquals(2L, afterSecond.getTotalQueriesReplayed());
        assertEquals(1L, afterSecond.getTotalErrors());
        assertEquals(50.0, afterSecond.getErrorRatePercentage());
    }

    @Test
    @DisplayName("Skip JDBC replay cleanly when no sandbox container is active")
    void testSkipWhenContainerIdle() {
        ContainerService idleContainer = new ContainerService(sessionRepository);
        ShadowReplayExecutorService executor = new ShadowReplayExecutorService(
                idleContainer, metricService, replayStreamService, new SqlExceptionAnalyzer());

        ShadowReplayExecutorService.ReplayStatus status = executor.replay(
                CdcRowEvent.builder().table("customers").operation("c").build(),
                "INSERT INTO customers (id) VALUES (99);"
        );
        assertEquals(ShadowReplayExecutorService.ReplayStatus.SKIPPED, status);
    }
}
