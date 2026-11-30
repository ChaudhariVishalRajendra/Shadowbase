package com.infotact.shadowbase.controller;

import com.infotact.shadowbase.service.CdcService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/cdc")
@CrossOrigin(origins = {"http://localhost:5173", "http://127.0.0.1:5173"}, allowCredentials = "true")
@Tag(name = "CDC & Kafka Streaming", description = "Endpoints to register and inspect Debezium MySQL Change Data Capture connectors and Kafka topics")
@Slf4j
public class CdcController {

    private final CdcService cdcService;

    @Autowired
    public CdcController(CdcService cdcService) {
        this.cdcService = cdcService;
    }

    @PostMapping("/connector/register")
    @Operation(summary = "Register Debezium MySQL connector",
               description = "Submits the Debezium MySQL CDC configuration to the Kafka Connect cluster (port 8083) to begin binlog capture.")
    @ApiResponse(responseCode = "200", description = "Connector registration result or existing status")
    public ResponseEntity<Map<String, Object>> registerConnector() {
        log.info("REST: Triggering Debezium connector registration");
        Map<String, Object> response = cdcService.registerConnector();
        return ResponseEntity.ok(response);
    }

    @GetMapping("/connector/status")
    @Operation(summary = "Get Debezium connector status",
               description = "Queries Kafka Connect for the live health status and task state of 'mock-mysql-connector'.")
    @ApiResponse(responseCode = "200", description = "Live connector status payload")
    public ResponseEntity<Map<String, Object>> getConnectorStatus() {
        Map<String, Object> status = cdcService.getConnectorStatus();
        return ResponseEntity.ok(status);
    }

    @GetMapping("/connector/config")
    @Operation(summary = "Get Debezium connector configuration JSON",
               description = "Returns the active Debezium connector JSON configuration used for registration.")
    @ApiResponse(responseCode = "200", description = "Connector JSON configuration string")
    public ResponseEntity<String> getConnectorConfig() {
        return ResponseEntity.ok(cdcService.getConnectorConfigJson());
    }

    @GetMapping("/topics")
    @Operation(summary = "List registered CDC Kafka topics",
               description = "Returns Kafka topics currently populated by Debezium CDC from MySQL binlog.")
    @ApiResponse(responseCode = "200", description = "List of topic names")
    public ResponseEntity<List<String>> getCdcTopics() {
        return ResponseEntity.ok(List.of(
                "mockserver.sample_shop.customers",
                "mockserver.sample_shop.orders",
                "schema-changes.sample_shop"
        ));
    }

    @GetMapping("/events/sample")
    @Operation(summary = "Fetch sample CDC change events",
               description = "Retrieves recent parsed change events (before/after payloads and operation types) emitted from MySQL binlog.")
    @ApiResponse(responseCode = "200", description = "List of recent sample change events")
    public ResponseEntity<List<Map<String, Object>>> getSampleCdcEvents() {
        return ResponseEntity.ok(cdcService.getSampleCdcEvents());
    }
}
