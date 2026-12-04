package com.infotact.shadowbase.service;

import com.infotact.shadowbase.dto.CdcRowEvent;
import com.infotact.shadowbase.dto.MetricResponse;
import com.infotact.shadowbase.dto.SqlExceptionDiagnostic;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Executes dynamically generated DML statements against the active ephemeral MySQL
 * shadow container via JDBC, intercepts SQLExceptions with vendor error analysis,
 * and broadcasts live metric/error updates over SSE.
 */
@Service
@Slf4j
public class ShadowReplayExecutorService {

    public enum ReplayStatus {
        APPLIED, FAILED, SKIPPED
    }

    private final ContainerService containerService;
    private final MetricService metricService;
    private final ReplayStreamService replayStreamService;
    private final SqlExceptionAnalyzer sqlExceptionAnalyzer;

    @Autowired
    public ShadowReplayExecutorService(
            ContainerService containerService,
            MetricService metricService,
            ReplayStreamService replayStreamService,
            SqlExceptionAnalyzer sqlExceptionAnalyzer) {
        this.containerService = containerService;
        this.metricService = metricService;
        this.replayStreamService = replayStreamService;
        this.sqlExceptionAnalyzer = sqlExceptionAnalyzer;
    }

    public ReplayStatus replay(CdcRowEvent event, String sql) {
        if (sql == null || sql.isBlank()) {
            return ReplayStatus.SKIPPED;
        }

        String jdbcUrl = containerService.getJdbcUrl();
        if (jdbcUrl == null) {
            log.debug("No active shadow sandbox container; skipping JDBC replay for SQL: {}", sql);
            return ReplayStatus.SKIPPED;
        }

        Long sessionId = containerService.getCurrentSessionId();
        String table = event != null && event.getTable() != null ? event.getTable() : "unknown";
        String op = event != null && event.getOperation() != null ? event.getOperation() : "unknown";

        try (Connection conn = DriverManager.getConnection(
                jdbcUrl,
                containerService.getUsername(),
                containerService.getPassword());
             Statement stmt = conn.createStatement()) {

            stmt.execute(sql);
            MetricResponse metrics = metricService.recordReplayOutcome(sessionId, true);
            broadcastMetrics(metrics);

            log.info("Shadow Replay APPLIED on session [{}]: {}", sessionId, sql);
            return ReplayStatus.APPLIED;

        } catch (SQLException sqlEx) {
            SqlExceptionDiagnostic diagnostic = sqlExceptionAnalyzer.analyze(sqlEx);
            log.warn("Shadow Replay SQL ERROR [Error {}: {}] on session [{}] (column={}): {}",
                    diagnostic.getVendorErrorCode(),
                    diagnostic.getErrorTitle(),
                    sessionId,
                    diagnostic.getMissingColumn(),
                    diagnostic.getMessage());

            MetricResponse metrics = metricService.recordReplayOutcome(sessionId, false);
            broadcastSqlException(sessionId, table, op, sql, diagnostic);
            broadcastMetrics(metrics);
            return ReplayStatus.FAILED;

        } catch (Exception ex) {
            log.error("Shadow Replay unexpected failure on session [{}]: {}", sessionId, ex.getMessage());

            SqlExceptionDiagnostic fallback = SqlExceptionDiagnostic.builder()
                    .vendorErrorCode(0)
                    .sqlState("")
                    .errorTitle("Execution Failure")
                    .message(ex.getMessage() != null ? ex.getMessage() : "Unknown replay failure")
                    .build();

            MetricResponse metrics = metricService.recordReplayOutcome(sessionId, false);
            broadcastSqlException(sessionId, table, op, sql, fallback);
            broadcastMetrics(metrics);
            return ReplayStatus.FAILED;
        }
    }

    private void broadcastMetrics(MetricResponse metrics) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", metrics.getSessionId());
        payload.put("totalQueriesReplayed", metrics.getTotalQueriesReplayed());
        payload.put("totalErrors", metrics.getTotalErrors());
        payload.put("errorRatePercentage", metrics.getErrorRatePercentage());
        payload.put("status", metrics.getStatus());
        replayStreamService.broadcastEvent("replay-metrics", payload);
    }

    private void broadcastSqlException(
            Long sessionId,
            String table,
            String op,
            String sql,
            SqlExceptionDiagnostic diagnostic) {

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", sessionId != null ? sessionId : 1L);
        payload.put("table", table);
        payload.put("failedOperation", op);
        payload.put("sql", sql);
        payload.put("sqlErrorCode", String.valueOf(diagnostic.getVendorErrorCode()));
        payload.put("sqlState", diagnostic.getSqlState());
        payload.put("errorTitle", diagnostic.getErrorTitle());
        if (diagnostic.getMissingColumn() != null) {
            payload.put("missingColumn", diagnostic.getMissingColumn());
        }
        payload.put("sqlExceptionText", diagnostic.getMessage());
        payload.put("timestamp", System.currentTimeMillis());

        replayStreamService.broadcastEvent("replay-error", payload);
    }
}
