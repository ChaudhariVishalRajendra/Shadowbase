package com.infotact.shadowbase;

import com.infotact.shadowbase.entity.MigrationRecord;
import com.infotact.shadowbase.repository.MigrationRecordRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "shadowbase.kafka.replay.auto-startup=false"
)
class MigrationExportControllerTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private MigrationRecordRepository migrationRecordRepository;

    private ResponseEntity<String> postExport(String sql, Long sessionId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Origin", "http://localhost:5173");
        String escapedSql = sql == null ? "" : sql.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
        String body = "{\"sessionId\":" + sessionId + ",\"sql\":\"" + escapedSql + "\"}";
        return restTemplate.exchange(
                "http://localhost:" + port + "/api/v1/migrations/export",
                HttpMethod.POST,
                new HttpEntity<>(body, headers),
                String.class
        );
    }

    @Test
    @DisplayName("Export valid multi-statement SQL as downloadable validated .sql file with metadata headers")
    void testExportValidMigrationScript() {
        ResponseEntity<String> res = postExport(
                "ALTER TABLE customers ADD COLUMN phone_number VARCHAR(20) NULL;\nCREATE INDEX idx_cust_phone ON customers(phone_number)",
                7L
        );

        assertEquals(HttpStatus.OK, res.getStatusCode());
        assertNotNull(res.getHeaders().getContentType());
        assertTrue(res.getHeaders().getContentType().toString().contains("application/sql"));
        assertNotNull(res.getHeaders().getContentDisposition().getFilename());
        assertTrue(res.getHeaders().getContentDisposition().getFilename().endsWith(".sql"));
        assertFalse(res.getHeaders().getContentDisposition().toString().contains("=?UTF-8"));
        assertEquals("LOW", res.getHeaders().getFirst("X-ShadowBase-Risk-Level"));
        assertEquals("2", res.getHeaders().getFirst("X-ShadowBase-Statement-Count"));
        assertTrue(res.getHeaders().getAccessControlExposeHeaders().contains("Content-Disposition"));

        String checksum = res.getHeaders().getFirst("X-ShadowBase-Checksum");
        assertNotNull(checksum);
        assertEquals(64, checksum.length());

        String sqlDoc = res.getBody();
        assertNotNull(sqlDoc);
        assertTrue(sqlDoc.contains("ShadowBase Validated Migration Script"));
        assertTrue(sqlDoc.contains("-- Session ID          : 7"));
        assertTrue(sqlDoc.contains("ALTER TABLE customers ADD COLUMN phone_number VARCHAR(20) NULL;"));
        assertTrue(sqlDoc.contains("CREATE INDEX idx_cust_phone ON customers"));
        assertTrue(sqlDoc.contains("phone_number"));
        assertTrue(sqlDoc.trim().endsWith(";"));
    }

    @Test
    @DisplayName("Include AST risk advisory comment when exporting destructive DDL")
    void testExportDestructiveMigrationIncludesAdvisory() {
        ResponseEntity<String> res = postExport("ALTER TABLE customers DROP COLUMN last_name;", 3L);

        assertEquals(HttpStatus.OK, res.getStatusCode());
        assertEquals("CRITICAL", res.getHeaders().getFirst("X-ShadowBase-Risk-Level"));
        assertNotNull(res.getBody());
        assertTrue(res.getBody().contains("-- AST Advisory [CRITICAL]:"));
    }

    @Test
    @DisplayName("Reject empty or syntactically invalid SQL on /migrations/export with HTTP 400")
    void testRejectInvalidAndEmptySqlExport() {
        ResponseEntity<String> badSyntax = postExport("ALTER TABLE ??? BROKEN;", 1L);
        assertEquals(HttpStatus.BAD_REQUEST, badSyntax.getStatusCode());
        assertNotNull(badSyntax.getBody());
        assertTrue(badSyntax.getBody().contains("SQL syntax validation failed"));

        ResponseEntity<String> emptyRes = postExport("   ", 1L);
        assertEquals(HttpStatus.BAD_REQUEST, emptyRes.getStatusCode());
        assertNotNull(emptyRes.getBody());
        assertTrue(emptyRes.getBody().contains("empty"));
    }

    @Test
    @DisplayName("Export persisted MigrationRecord by ID and return 404 for missing ID")
    void testExportRecordedMigrationById() {
        MigrationRecord saved = migrationRecordRepository.save(MigrationRecord.builder()
                .sessionId(12L)
                .rawSql("ALTER TABLE customers ADD COLUMN verified BOOLEAN DEFAULT TRUE;")
                .status("APPLIED")
                .executionTimeMs(14)
                .build());

        ResponseEntity<String> res = restTemplate.getForEntity(
                "http://localhost:" + port + "/api/v1/migrations/export/" + saved.getId(),
                String.class
        );
        assertEquals(HttpStatus.OK, res.getStatusCode());
        assertNotNull(res.getBody());
        assertTrue(res.getBody().contains("-- Migration Record ID : " + saved.getId()));
        assertTrue(res.getBody().contains("ALTER TABLE customers ADD COLUMN verified"));

        ResponseEntity<String> missing = restTemplate.getForEntity(
                "http://localhost:" + port + "/api/v1/migrations/export/999999",
                String.class
        );
        assertEquals(HttpStatus.NOT_FOUND, missing.getStatusCode());
    }
}
