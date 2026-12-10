package com.infotact.shadowbase.controller;

import com.infotact.shadowbase.dto.MigrationApplyRequest;
import com.infotact.shadowbase.dto.MigrationApplyResponse;
import com.infotact.shadowbase.dto.SqlAnalysisRequest;
import com.infotact.shadowbase.dto.SqlAnalysisResponse;
import com.infotact.shadowbase.entity.MigrationRecord;
import com.infotact.shadowbase.service.MigrationService;
import com.infotact.shadowbase.service.MigrationService.ValidatedMigrationExport;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/api/v1/migrations")
@CrossOrigin(
        origins = {"http://localhost:5173", "http://127.0.0.1:5173"},
        allowCredentials = "true",
        exposedHeaders = {
                "Content-Disposition",
                "X-ShadowBase-Risk-Level",
                "X-ShadowBase-Statement-Count",
                "X-ShadowBase-Checksum"
        }
)
@Tag(name = "Schema Migration", description = "Endpoints to validate, benchmark, and execute DDL/DML migrations in the sandbox")
@Slf4j
public class MigrationController {

    private final MigrationService migrationService;

    @Autowired
    public MigrationController(MigrationService migrationService) {
        this.migrationService = migrationService;
    }

    @PostMapping("/apply")
    @Operation(summary = "Execute migration script",
               description = "Applies a user-supplied SQL DDL/DML migration statement to the target database/sandbox, capturing precise execution time and affected row counts.")
    @ApiResponse(responseCode = "200", description = "Migration execution outcome with timing benchmarks")
    public ResponseEntity<MigrationApplyResponse> applyMigration(@RequestBody MigrationApplyRequest request) {
        log.info("REST: Received request to apply migration: {}", request.getSql());
        MigrationApplyResponse response = migrationService.applyMigration(request);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/analyze")
    @Operation(summary = "Analyze SQL script via JSqlParser AST",
               description = "Inspects the SQL migration using JSqlParser Abstract Syntax Tree (AST) before execution to detect destructive operations and syntax issues.")
    @ApiResponse(responseCode = "200", description = "AST safety analysis result with risk level and warnings")
    public ResponseEntity<SqlAnalysisResponse> analyzeMigration(@RequestBody SqlAnalysisRequest request) {
        String sql = request != null ? request.getSql() : "";
        return ResponseEntity.ok(migrationService.analyzeSqlWithAst(sql));
    }

    @GetMapping("/history")
    @Operation(summary = "Fetch all migration audit history",
               description = "Retrieves all recorded migration audit logs across sandbox sessions, ordered newest first.")
    @ApiResponse(responseCode = "200", description = "List of all recorded migration audit entries")
    public ResponseEntity<List<MigrationRecord>> getAllHistory() {
        return ResponseEntity.ok(migrationService.getAllHistory());
    }

    @GetMapping("/history/{sessionId}")
    @Operation(summary = "Fetch migration execution history",
               description = "Retrieves all applied migrations and recorded execution metrics for a specific sandbox session.")
    @ApiResponse(responseCode = "200", description = "List of recorded migration execution history entries")
    public ResponseEntity<List<MigrationRecord>> getHistory(
            @Parameter(description = "ID of the sandbox migration session", required = true)
            @PathVariable Long sessionId) {
        List<MigrationRecord> history = migrationService.getHistory(sessionId);
        return ResponseEntity.ok(history);
    }

    @PostMapping("/export")
    @Operation(summary = "Export validated migration script",
               description = "Validates SQL syntax with JSqlParser AST and returns a clean, formatted .sql migration file with metadata headers.")
    @ApiResponse(responseCode = "200", description = "Downloadable validated .sql migration script")
    public ResponseEntity<?> exportValidatedMigration(@RequestBody(required = false) SqlAnalysisRequest request) {
        String sql = request != null ? request.getSql() : "";
        Long sessionId = request != null ? request.getSessionId() : null;
        try {
            ValidatedMigrationExport exported = migrationService.exportValidatedMigration(sql, sessionId);
            return buildSqlExportResponse(exported);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("errorMessage", ex.getMessage()));
        }
    }

    @GetMapping("/export/{migrationId}")
    @Operation(summary = "Export recorded migration by ID",
               description = "Downloads an audit-logged migration run as a clean formatted .sql file.")
    @ApiResponse(responseCode = "200", description = "Downloadable .sql file for the requested migration record")
    public ResponseEntity<?> exportMigrationRecord(
            @Parameter(description = "ID of the migration audit record", required = true)
            @PathVariable Long migrationId) {
        try {
            ValidatedMigrationExport exported = migrationService.exportRecordedMigration(migrationId);
            return buildSqlExportResponse(exported);
        } catch (NoSuchElementException ex) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("errorMessage", ex.getMessage()));
        }
    }

    private ResponseEntity<byte[]> buildSqlExportResponse(ValidatedMigrationExport exported) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("application", "sql", StandardCharsets.UTF_8));
        headers.setContentDisposition(
                ContentDisposition.attachment().filename(exported.filename()).build());
        headers.add("X-ShadowBase-Risk-Level", exported.riskLevel());
        headers.add("X-ShadowBase-Statement-Count", String.valueOf(exported.statementCount()));
        if (exported.checksum() != null) {
            headers.add("X-ShadowBase-Checksum", exported.checksum());
        }
        return ResponseEntity.ok()
                .headers(headers)
                .body(exported.content().getBytes(StandardCharsets.UTF_8));
    }
}
