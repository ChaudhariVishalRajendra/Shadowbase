package com.infotact.shadowbase.controller;

import com.infotact.shadowbase.dto.SandboxResponse;
import com.infotact.shadowbase.dto.SandboxStartRequest;
import com.infotact.shadowbase.service.ContainerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/sandbox")
@CrossOrigin(origins = {"http://localhost:5173", "http://127.0.0.1:5173"}, allowCredentials = "true")
@Tag(name = "Sandbox Management", description = "Endpoints to provision, monitor, and teardown ephemeral MySQL 8.0 Testcontainers")
@Slf4j
public class SandboxController {

    private final ContainerService containerService;

    @Autowired
    public SandboxController(ContainerService containerService) {
        this.containerService = containerService;
    }

    @PostMapping("/start")
    @Operation(summary = "Spin up ephemeral MySQL 8.0 container",
               description = "Dynamically launches an isolated Docker container configured with ROW binary logging and GTID mode, initializing the base schema and exposing an ephemeral mapped port.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "201", description = "Sandbox container successfully provisioned"),
            @ApiResponse(responseCode = "500", description = "Failed to communicate with Docker daemon or start container")
    })
    public ResponseEntity<SandboxResponse> startSandbox(@RequestBody(required = false) SandboxStartRequest request) {
        String sessionName = (request != null && request.getSessionName() != null)
                ? request.getSessionName()
                : "Migration-Session";

        log.info("API Request: POST /api/v1/sandbox/start for session '{}'", sessionName);
        SandboxResponse response = containerService.startSandbox(sessionName);

        if ("FAILED".equals(response.getStatus())) {
            log.error("Failed to initialize sandbox for session '{}'", sessionName);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }

        log.info("Sandbox started successfully. Mapped Port: {}", response.getMappedPort());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/stop")
    @Operation(summary = "Teardown ephemeral MySQL sandbox",
               description = "Gracefully shuts down and purges the active ephemeral MySQL Testcontainer, reclaiming allocated ports and memory.")
    @ApiResponse(responseCode = "200", description = "Sandbox container stopped and purged successfully")
    public ResponseEntity<SandboxResponse> stopSandbox() {
        log.info("API Request: POST /api/v1/sandbox/stop");
        SandboxResponse response = containerService.stopSandbox();
        return ResponseEntity.ok(response);
    }

    @GetMapping("/status")
    @Operation(summary = "Get current sandbox status",
               description = "Returns current container lifecycle status (RUNNING, STOPPED, FAILED), container ID, mapped host port, and database credentials.")
    @ApiResponse(responseCode = "200", description = "Current sandbox operational status")
    public ResponseEntity<SandboxResponse> getStatus() {
        SandboxResponse response = containerService.getStatus();
        return ResponseEntity.ok(response);
    }
}
