package com.infotact.shadowbase.controller;

import com.infotact.shadowbase.dto.HealthResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@CrossOrigin(origins = {"http://localhost:5173", "http://127.0.0.1:5173"}, allowCredentials = "true")
@Tag(name = "Health & Readiness", description = "Endpoints for platform liveness and system health monitoring")
@Slf4j
public class HealthController {

    @GetMapping("/health")
    @Operation(summary = "Check backend service health", description = "Returns operational status, timestamp, and readiness message of the ShadowBase API.")
    @ApiResponse(responseCode = "200", description = "Service is operational and ready to process requests")
    public ResponseEntity<HealthResponse> checkHealth() {
        log.info("API Request: GET /api/v1/health");
        HealthResponse response = new HealthResponse(
            "UP",
            "ShadowBase Backend",
            "Backend is operational and ready for sandbox operations.",
            System.currentTimeMillis()
        );
        return ResponseEntity.ok(response);
    }
}
