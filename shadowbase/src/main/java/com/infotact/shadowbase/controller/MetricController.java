package com.infotact.shadowbase.controller;

import com.infotact.shadowbase.dto.MetricResponse;
import com.infotact.shadowbase.service.MetricService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/metrics")
@CrossOrigin(origins = {"http://localhost:5173", "http://127.0.0.1:5173"}, allowCredentials = "true")
@Tag(name = "Metrics & Benchmarking", description = "Endpoints to retrieve migration performance metrics and latency benchmarks")
@Slf4j
public class MetricController {

    private final MetricService metricService;

    @Autowired
    public MetricController(MetricService metricService) {
        this.metricService = metricService;
    }

    @GetMapping("/{sessionId}")
    @Operation(summary = "Get metrics by session ID",
               description = "Returns recorded performance metrics (latency, memory delta, lock duration, affected rows) for a specific migration session.")
    @ApiResponse(responseCode = "200", description = "Session execution metrics")
    public ResponseEntity<MetricResponse> getMetricsBySessionId(
            @Parameter(description = "Migration session ID", required = true)
            @PathVariable Long sessionId) {
        log.info("REST: Received request for metrics of session ID: {}", sessionId);
        MetricResponse response = metricService.getMetricsForSession(sessionId);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/latest")
    @Operation(summary = "Get latest execution metrics",
               description = "Returns real-time migration metrics from the most recent test or simulation run.")
    @ApiResponse(responseCode = "200", description = "Latest available performance metrics")
    public ResponseEntity<MetricResponse> getLatestMetrics() {
        log.info("REST: Received request for latest metrics");
        MetricResponse response = metricService.getLatestMetrics();
        return ResponseEntity.ok(response);
    }
}
