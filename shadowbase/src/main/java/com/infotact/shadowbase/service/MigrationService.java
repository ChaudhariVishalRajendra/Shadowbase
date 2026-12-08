package com.infotact.shadowbase.service;

import com.infotact.shadowbase.dto.MigrationApplyRequest;
import com.infotact.shadowbase.dto.MigrationApplyResponse;
import com.infotact.shadowbase.dto.SqlAnalysisResponse;
import com.infotact.shadowbase.dto.SqlExceptionDiagnostic;
import com.infotact.shadowbase.entity.MigrationRecord;
import com.infotact.shadowbase.repository.MigrationRecordRepository;
import lombok.extern.slf4j.Slf4j;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statements;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

@Service
@Slf4j
public class MigrationService {

    private final ContainerService containerService;
    private final MigrationRecordRepository migrationRecordRepository;
    private final SqlAnalysisService sqlAnalysisService;
    private final SqlExceptionAnalyzer sqlExceptionAnalyzer;

    public MigrationService(ContainerService containerService,
                            MigrationRecordRepository migrationRecordRepository,
                            SqlAnalysisService sqlAnalysisService) {
        this(containerService, migrationRecordRepository, sqlAnalysisService, new SqlExceptionAnalyzer());
    }

    @Autowired
    public MigrationService(ContainerService containerService,
                            MigrationRecordRepository migrationRecordRepository,
                            SqlAnalysisService sqlAnalysisService,
                            SqlExceptionAnalyzer sqlExceptionAnalyzer) {
        this.containerService = containerService;
        this.migrationRecordRepository = migrationRecordRepository;
        this.sqlAnalysisService = sqlAnalysisService;
        this.sqlExceptionAnalyzer = sqlExceptionAnalyzer != null ? sqlExceptionAnalyzer : new SqlExceptionAnalyzer();
    }

    public MigrationApplyResponse applyMigration(MigrationApplyRequest request) {
        String rawSql = request != null ? request.getSql() : null;
        Long requestedSessionId = request != null ? request.getSessionId() : null;
        Long effectiveSessionId = requestedSessionId != null
                ? requestedSessionId
                : (containerService.getCurrentSessionId() != null ? containerService.getCurrentSessionId() : 1L);

        if (rawSql == null || rawSql.isBlank()) {
            return failedResponse(null, effectiveSessionId, 0, 0, containerService.getMappedPort(),
                    "SQL migration script cannot be empty.", List.of());
        }

        log.info("Applying SQL migration for session [{}]: {}", effectiveSessionId, rawSql);

        String jdbcUrl = containerService.getJdbcUrl();
        if (jdbcUrl == null) {
            return failedResponse(null, effectiveSessionId, 0, 0, null,
                    "No active MySQL sandbox container is running. Click 'Launch Sandbox' first.", List.of());
        }

        Integer targetPort = containerService.getMappedPort();
        List<String> warnings = sqlAnalysisService.summarizeRiskMessages(rawSql);
        List<String> executableStatements = splitExecutableStatements(rawSql);
        if (executableStatements.isEmpty()) {
            return failedResponse(null, effectiveSessionId, 0, 0, targetPort,
                    "No executable SQL statements found after stripping comments.", warnings);
        }

        long startNanos = System.nanoTime();
        int executedCount = 0;
        String checksum = computeSqlChecksum(rawSql);

        try (Connection conn = DriverManager.getConnection(
                jdbcUrl,
                containerService.getUsername(),
                containerService.getPassword());
             Statement stmt = conn.createStatement()) {

            try {
                for (String statementSql : executableStatements) {
                    stmt.execute(statementSql);
                    executedCount++;
                }

                int elapsedMs = toElapsedMs(startNanos);
                writeShadowMysqlAuditLog(
                        conn, effectiveSessionId, rawSql, "APPLIED",
                        elapsedMs, executedCount, targetPort, checksum, null);

                MigrationRecord record = persistAuditRecord(
                        effectiveSessionId, rawSql, "APPLIED",
                        elapsedMs, executedCount, targetPort, checksum, null);
                log.info("Migration [ID: {}] applied {} statement(s) successfully in {} ms",
                        record.getId(), executedCount, elapsedMs);

                return MigrationApplyResponse.builder()
                        .migrationId(record.getId())
                        .sessionId(record.getSessionId())
                        .status("APPLIED")
                        .executionTimeMs(elapsedMs)
                        .statementsExecuted(executedCount)
                        .targetPort(targetPort)
                        .warnings(warnings)
                        .build();

            } catch (SQLException sqlEx) {
                int elapsedMs = toElapsedMs(startNanos);
                SqlExceptionDiagnostic diagnostic = sqlExceptionAnalyzer.analyze(sqlEx);
                String formattedError = diagnostic.getVendorErrorCode() != 0
                        ? String.format("[Error %d: %s] %s",
                                diagnostic.getVendorErrorCode(),
                                diagnostic.getErrorTitle(),
                                diagnostic.getMessage())
                        : diagnostic.getMessage();
                log.error("Migration SQL failure after {} statement(s): {}", executedCount, formattedError);

                writeShadowMysqlAuditLog(
                        conn, effectiveSessionId, rawSql, "FAILED",
                        elapsedMs, executedCount, targetPort, checksum, formattedError);
                MigrationRecord record = persistAuditRecord(
                        effectiveSessionId, rawSql, "FAILED",
                        elapsedMs, executedCount, targetPort, checksum, formattedError);
                return failedResponse(record.getId(), record.getSessionId(), elapsedMs, executedCount,
                        targetPort, formattedError, warnings);
            }

        } catch (Exception ex) {
            int elapsedMs = toElapsedMs(startNanos);
            String message = ex.getMessage() != null ? ex.getMessage() : "Unexpected migration execution error";
            log.error("Migration execution failed: {}", message);

            MigrationRecord record = persistAuditRecord(
                    effectiveSessionId, rawSql, "FAILED",
                    elapsedMs, executedCount, targetPort, checksum, message);
            return failedResponse(record.getId(), record.getSessionId(), elapsedMs, executedCount,
                    targetPort, message, warnings);
        }
    }

    private MigrationApplyResponse failedResponse(Long migrationId, Long sessionId, int elapsedMs,
                                                  int statementsExecuted, Integer targetPort,
                                                  String errorMessage, List<String> warnings) {
        return MigrationApplyResponse.builder()
                .migrationId(migrationId)
                .sessionId(sessionId)
                .status("FAILED")
                .executionTimeMs(elapsedMs)
                .statementsExecuted(statementsExecuted)
                .targetPort(targetPort)
                .errorMessage(errorMessage)
                .warnings(warnings)
                .build();
    }

    private MigrationRecord persistAuditRecord(Long sessionId, String rawSql, String status, int elapsedMs,
                                               int statementsExecuted, Integer targetPort,
                                               String checksum, String errorMessage) {
        MigrationRecord record = MigrationRecord.builder()
                .sessionId(sessionId)
                .rawSql(rawSql)
                .status(status)
                .executionTimeMs(elapsedMs)
                .statementsExecuted(statementsExecuted)
                .targetPort(targetPort)
                .checksum(checksum)
                .errorMessage(errorMessage)
                .build();
        return migrationRecordRepository.save(record);
    }

    private void writeShadowMysqlAuditLog(Connection conn, Long sessionId, String rawSql, String status,
                                          int elapsedMs, int statementsExecuted, Integer targetPort,
                                          String checksum, String errorMessage) {
        String createAuditTableSql = """
                CREATE TABLE IF NOT EXISTS migration_record (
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
                """;
        String insertAuditSql = """
                INSERT INTO migration_record
                (session_id, raw_sql, status, execution_time_ms, statements_executed, target_port, checksum, error_message)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;

        try (Statement ddlStmt = conn.createStatement()) {
            ddlStmt.execute(createAuditTableSql);
        } catch (SQLException auditEx) {
            log.warn("Unable to ensure migration_record table inside shadow MySQL container: {}", auditEx.getMessage());
            return;
        }

        try (PreparedStatement ps = conn.prepareStatement(insertAuditSql)) {
            ps.setLong(1, sessionId);
            ps.setString(2, rawSql);
            ps.setString(3, status);
            ps.setInt(4, elapsedMs);
            ps.setInt(5, statementsExecuted);
            if (targetPort != null) {
                ps.setInt(6, targetPort);
            } else {
                ps.setNull(6, Types.INTEGER);
            }
            ps.setString(7, checksum);
            ps.setString(8, errorMessage);
            ps.executeUpdate();
        } catch (SQLException auditEx) {
            log.warn("Unable to write migration_record entry inside shadow MySQL container: {}", auditEx.getMessage());
        }
    }

    private String computeSqlChecksum(String rawSql) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawSql.trim().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception ex) {
            return null;
        }
    }

    private List<String> splitExecutableStatements(String rawSql) {
        List<String> statements = new ArrayList<>();
        try {
            Statements parsed = CCJSqlParserUtil.parseStatements(rawSql);
            for (net.sf.jsqlparser.statement.Statement st : parsed.getStatements()) {
                if (st != null) {
                    String text = st.toString().trim();
                    if (!text.isEmpty()) {
                        statements.add(text);
                    }
                }
            }
            if (!statements.isEmpty()) {
                return statements;
            }
        } catch (Exception ignored) {
            // Fall back to sending comment-trimmed SQL directly to MySQL when vendor clauses exceed JSqlParser grammar.
        }

        String withoutLineComments = rawSql.replaceAll("(?m)^\\s*--.*$", "").trim();
        if (!withoutLineComments.isEmpty()) {
            statements.add(withoutLineComments);
        }
        return statements;
    }

    private int toElapsedMs(long startNanos) {
        return (int) Math.max(0L, Math.round((System.nanoTime() - startNanos) / 1_000_000.0));
    }

    public List<MigrationRecord> getHistory(Long sessionId) {
        return migrationRecordRepository.findBySessionIdOrderByIdDesc(sessionId);
    }

    public List<MigrationRecord> getAllHistory() {
        return migrationRecordRepository.findAllByOrderByIdDesc();
    }

    public SqlAnalysisResponse analyzeSqlWithAst(String sql) {
        return sqlAnalysisService.analyze(sql);
    }
}
