package com.infotact.shadowbase;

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
class ApiEndpointsSmokeTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    private ResponseEntity<String> requestWithCors(String path, HttpMethod method, String jsonBody) {
        System.setProperty("sun.net.http.allowRestrictedHeaders", "true");
        HttpHeaders headers = new HttpHeaders();
        headers.set("Origin", "http://localhost:5173");
        if (jsonBody != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        HttpEntity<String> entity = new HttpEntity<>(jsonBody, headers);
        return restTemplate.exchange("http://localhost:" + port + path, method, entity, String.class);
    }

    @Test
    @DisplayName("Probe all REST endpoints, Swagger OpenAPI UI, and CORS headers")
    void testAllEndpointsAndSwagger() {
        String[][] getRoutes = {
                {"/api/v1/health", "200"},
                {"/api/v1/metrics/latest", "200"},
                {"/api/v1/metrics/1", "200"},
                {"/api/v1/sandbox/status", "200"},
                {"/api/v1/cdc/topics", "200"},
                {"/api/v1/cdc/connector/config", "200"},
                {"/api/v1/cdc/connector/status", "200"},
                {"/api/v1/cdc/events/sample", "200"},
                {"/api/v1/cdc/consumer/stats", "200"},
                {"/api/v1/replay/preview", "200"},
                {"/api/v1/replay/errors", "200"},
                {"/api/v1/replay/errors/1", "200"},
                {"/api/v1/traffic/status", "200"},
                {"/api/v1/migrations/history", "200"},
                {"/api/v1/migrations/history/1", "200"},
                {"/v3/api-docs", "200"},
                {"/swagger-ui/index.html", "200"}
        };

        for (String[] route : getRoutes) {
            ResponseEntity<String> res = requestWithCors(route[0], HttpMethod.GET, null);
            System.out.println("SMOKE GET " + route[0] + " => HTTP " + res.getStatusCode().value()
                    + " | ACAO=" + res.getHeaders().getAccessControlAllowOrigin()
                    + " | LEN=" + (res.getBody() != null ? res.getBody().length() : 0));
            assertEquals(Integer.parseInt(route[1]), res.getStatusCode().value(), "Failed on GET " + route[0]);
        }

        // POST routes (when Docker is stopped, /sandbox/start returns 500 cleanly, /traffic/* returns 200 with success=false)
        ResponseEntity<String> seedRes = requestWithCors("/api/v1/traffic/seed", HttpMethod.POST, null);
        System.out.println("SMOKE POST /api/v1/traffic/seed => HTTP " + seedRes.getStatusCode().value() + " | " + seedRes.getBody());
        assertEquals(200, seedRes.getStatusCode().value());

        ResponseEntity<String> simRes = requestWithCors("/api/v1/traffic/simulate?count=2", HttpMethod.POST, null);
        System.out.println("SMOKE POST /api/v1/traffic/simulate => HTTP " + simRes.getStatusCode().value() + " | " + simRes.getBody());
        assertEquals(200, simRes.getStatusCode().value());

        ResponseEntity<String> cdcRegRes = requestWithCors("/api/v1/cdc/connector/register", HttpMethod.POST, null);
        System.out.println("SMOKE POST /api/v1/cdc/connector/register => HTTP " + cdcRegRes.getStatusCode().value() + " | " + cdcRegRes.getBody());
        assertEquals(200, cdcRegRes.getStatusCode().value());

        ResponseEntity<String> migRes = requestWithCors("/api/v1/migrations/apply", HttpMethod.POST,
                "{\"sessionId\":1,\"sql\":\"ALTER TABLE customers ADD COLUMN test_col VARCHAR(20);\"}");
        System.out.println("SMOKE POST /api/v1/migrations/apply => HTTP " + migRes.getStatusCode().value() + " | " + migRes.getBody());
        assertEquals(200, migRes.getStatusCode().value());

        ResponseEntity<String> analyzeRes = requestWithCors("/api/v1/migrations/analyze", HttpMethod.POST,
                "{\"sessionId\":1,\"sql\":\"ALTER TABLE customers DROP COLUMN last_name;\"}");
        System.out.println("SMOKE POST /api/v1/migrations/analyze => HTTP " + analyzeRes.getStatusCode().value() + " | " + analyzeRes.getBody());
        assertEquals(200, analyzeRes.getStatusCode().value());
        assertTrue(analyzeRes.getBody().contains("CRITICAL"));

        ResponseEntity<String> stopRes = requestWithCors("/api/v1/sandbox/stop", HttpMethod.POST, null);
        System.out.println("SMOKE POST /api/v1/sandbox/stop => HTTP " + stopRes.getStatusCode().value() + " | " + stopRes.getBody());
        assertEquals(200, stopRes.getStatusCode().value());
    }
}
