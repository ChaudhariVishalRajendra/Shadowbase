package com.infotact.shadowbase;

import com.infotact.shadowbase.dto.SqlAnalysisResponse;
import com.infotact.shadowbase.service.MigrationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "shadowbase.kafka.replay.auto-startup=false")
class MigrationAstAnalyzeTest {

    @Autowired
    private MigrationService migrationService;

    @Test
    @DisplayName("Detect CRITICAL DROP COLUMN via JSqlParser AST")
    void testAnalyzeDropColumnAst() {
        SqlAnalysisResponse res = migrationService.analyzeSqlWithAst(
                "ALTER TABLE customers DROP COLUMN last_name;"
        );

        assertTrue(res.isValidSyntax());
        assertEquals("CRITICAL", res.getRiskLevel());
        assertEquals("ALTER_TABLE", res.getStatementType());
        assertEquals("customers", res.getTargetTable());
        assertTrue(res.getAffectedColumns().contains("last_name"));
        assertFalse(res.getWarnings().isEmpty());
        assertEquals("last_name", res.getWarnings().get(0).getTargetColumn());
    }

    @Test
    @DisplayName("Allow safe additive DDL with LOW risk")
    void testAnalyzeSafeAddColumn() {
        SqlAnalysisResponse res = migrationService.analyzeSqlWithAst(
                "ALTER TABLE customers ADD COLUMN phone_number VARCHAR(20) NULL;"
        );

        assertTrue(res.isValidSyntax());
        assertEquals("LOW", res.getRiskLevel());
        assertEquals("ALTER_TABLE", res.getStatementType());
        assertEquals("customers", res.getTargetTable());
        assertTrue(res.getWarnings().isEmpty());
    }

    @Test
    @DisplayName("Detect DROP TABLE and syntax errors via JSqlParser")
    void testAnalyzeDropTableAndInvalidSyntax() {
        SqlAnalysisResponse dropTable = migrationService.analyzeSqlWithAst("DROP TABLE customers;");
        assertTrue(dropTable.isValidSyntax());
        assertEquals("CRITICAL", dropTable.getRiskLevel());
        assertEquals("DROP_TABLE", dropTable.getStatementType());
        assertEquals("customers", dropTable.getTargetTable());

        SqlAnalysisResponse badSql = migrationService.analyzeSqlWithAst("ALTER TABLE ??? BROKEN;");
        assertFalse(badSql.isValidSyntax());
        assertEquals("INVALID_SQL", badSql.getStatementType());
        assertNotNull(badSql.getSyntaxError());
        assertFalse(badSql.getWarnings().isEmpty());
    }
}
