package com.infotact.shadowbase;

import com.infotact.shadowbase.dto.SqlExceptionDiagnostic;
import com.infotact.shadowbase.service.SqlExceptionAnalyzer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;

class SqlExceptionAnalyzerTest {

    private final SqlExceptionAnalyzer analyzer = new SqlExceptionAnalyzer();

    @Test
    @DisplayName("Extract MySQL Error 1054 and missing column name from Unknown column SQLException")
    void testAnalyzeUnknownColumn1054() {
        SQLException ex = new SQLException("Unknown column 'last_name' in 'field list'", "42S22", 1054);
        SqlExceptionDiagnostic diag = analyzer.analyze(ex);

        assertEquals(1054, diag.getVendorErrorCode());
        assertEquals("42S22", diag.getSqlState());
        assertEquals("Unknown Column", diag.getErrorTitle());
        assertEquals("last_name", diag.getMissingColumn());
    }

    @Test
    @DisplayName("Extract MySQL Error 1364 and 1048 offending column names")
    void testAnalyzeDefaultValueAndNotNullErrors() {
        SQLException defaultEx = new SQLException("Field 'phone_number' doesn't have a default value", "HY000", 1364);
        SqlExceptionDiagnostic d1 = analyzer.analyze(defaultEx);
        assertEquals(1364, d1.getVendorErrorCode());
        assertEquals("Missing Default Value", d1.getErrorTitle());
        assertEquals("phone_number", d1.getMissingColumn());

        SQLException nullEx = new SQLException("Column 'email' cannot be null", "23000", 1048);
        SqlExceptionDiagnostic d2 = analyzer.analyze(nullEx);
        assertEquals(1048, d2.getVendorErrorCode());
        assertEquals("NOT NULL Constraint Violation", d2.getErrorTitle());
        assertEquals("email", d2.getMissingColumn());
    }

    @Test
    @DisplayName("Extract H2 Column not found error 42122 and MySQL 1146 missing table")
    void testAnalyzeH2AndMissingTable() {
        SQLException h2Ex = new SQLException("Column \"LAST_NAME\" not found", "42S22", 42122);
        SqlExceptionDiagnostic d1 = analyzer.analyze(h2Ex);
        assertEquals(42122, d1.getVendorErrorCode());
        assertEquals("LAST_NAME", d1.getMissingColumn());

        SQLException tableEx = new SQLException("Table 'sample_shop.orders' doesn't exist", "42S02", 1146);
        SqlExceptionDiagnostic d2 = analyzer.analyze(tableEx);
        assertEquals(1146, d2.getVendorErrorCode());
        assertEquals("Table Doesn't Exist", d2.getErrorTitle());
        assertNull(d2.getMissingColumn());
    }
}
