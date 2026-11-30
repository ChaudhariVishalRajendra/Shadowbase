package com.infotact.shadowbase.controller;

import com.infotact.shadowbase.service.TrafficSimulationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/traffic")
@CrossOrigin(origins = {"http://localhost:5173", "http://127.0.0.1:5173"}, allowCredentials = "true")
@Tag(name = "Traffic Simulation", description = "Endpoints to generate synthetic read/write database traffic during migrations")
@Slf4j
public class TrafficController {

    private final TrafficSimulationService trafficService;

    @Autowired
    public TrafficController(TrafficSimulationService trafficService) {
        this.trafficService = trafficService;
    }

    @PostMapping("/seed")
    @Operation(summary = "Seed mock MySQL database",
               description = "Populates customers and orders tables in sample_shop database with an initial mock dataset.")
    @ApiResponse(responseCode = "200", description = "Seed execution result summary")
    public ResponseEntity<Map<String, Object>> seedInitialData() {
        log.info("REST: Request to seed Mock MySQL with realistic data");
        Map<String, Object> result = trafficService.seedInitialData();
        return ResponseEntity.ok(result);
    }

    @PostMapping("/simulate")
    @Operation(summary = "Simulate transactional workload",
               description = "Generates N random insert/update transactions to simulate background production load during schema migration.")
    @ApiResponse(responseCode = "200", description = "Traffic simulation transaction batch outcome")
    public ResponseEntity<Map<String, Object>> simulateTraffic(
            @Parameter(description = "Number of transactions to simulate", example = "10")
            @RequestParam(defaultValue = "10") int count) {
        log.info("REST: Simulating {} traffic transactions", count);
        Map<String, Object> result = trafficService.simulateTransactions(count);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/status")
    @Operation(summary = "Get simulation status",
               description = "Returns current traffic simulation activity, total transactions processed, and simulation status.")
    @ApiResponse(responseCode = "200", description = "Current traffic status")
    public ResponseEntity<Map<String, Object>> getTrafficStatus() {
        Map<String, Object> status = trafficService.getTrafficStatus();
        return ResponseEntity.ok(status);
    }
}
