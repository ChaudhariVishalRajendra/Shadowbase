package com.infotact.shadowbase.service;

import com.infotact.shadowbase.dto.SqlExceptionDiagnostic;
import org.springframework.stereotype.Service;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Day 20: Inspects intercepted SQLException instances to extract MySQL vendor error codes,
 * SQLSTATE values, human-readable failure categories, and offending/missing column names.
 */
@Service
public class SqlExceptionAnalyzer {

    private static final Map<Integer, String> ERROR_TITLES = Map.ofEntries(
            Map.entry(1054, "Unknown Column"),
            Map.entry(1146, "Table Doesn't Exist"),
            Map.entry(1364, "Missing Default Value"),
            Map.entry(1048, "NOT NULL Constraint Violation"),
            Map.entry(1062, "Duplicate Entry"),
            Map.entry(1060, "Duplicate Column Name"),
            Map.entry(1091, "Column/Key Doesn't Exist"),
            Map.entry(1292, "Incorrect Datetime / Value"),
            Map.entry(1452, "Foreign Key Constraint Fails"),
            Map.entry(1265, "Data Truncated for Column"),
            Map.entry(1406, "Data Too Long for Column"),
            Map.entry(42122, "Unknown Column")
    );

    private static final List<Pattern> COLUMN_PATTERNS = List.of(
            Pattern.compile("Unknown column '([^']+)'", Pattern.CASE_INSENSITIVE),
            Pattern.compile("Field '([^']+)' doesn't have a default value", Pattern.CASE_INSENSITIVE),
            Pattern.compile("Column '([^']+)' cannot be null", Pattern.CASE_INSENSITIVE),
            Pattern.compile("Data truncated for column '([^']+)'", Pattern.CASE_INSENSITIVE),
            Pattern.compile("Data too long for column '([^']+)'", Pattern.CASE_INSENSITIVE),
            Pattern.compile("Column \"([^\"]+)\" not found", Pattern.CASE_INSENSITIVE)
    );

    public SqlExceptionDiagnostic analyze(SQLException sqlEx) {
        if (sqlEx == null) {
            return SqlExceptionDiagnostic.builder()
                    .vendorErrorCode(0)
                    .sqlState("")
                    .errorTitle("SQL Exception")
                    .message("Unknown SQL failure")
                    .build();
        }

        int code = sqlEx.getErrorCode();
        String sqlState = sqlEx.getSQLState() != null ? sqlEx.getSQLState() : "";
        String message = sqlEx.getMessage() != null ? sqlEx.getMessage() : "SQL execution failed";
        String title = ERROR_TITLES.getOrDefault(code, "SQL Execution Error");
        String missingColumn = extractColumnName(message);

        return SqlExceptionDiagnostic.builder()
                .vendorErrorCode(code)
                .sqlState(sqlState)
                .errorTitle(title)
                .missingColumn(missingColumn)
                .message(message)
                .build();
    }

    public String extractColumnName(String message) {
        if (message == null || message.isBlank()) {
            return null;
        }
        for (Pattern pattern : COLUMN_PATTERNS) {
            Matcher matcher = pattern.matcher(message);
            if (matcher.find()) {
                return matcher.group(1);
            }
        }
        return null;
    }
}
