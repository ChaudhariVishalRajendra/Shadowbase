package com.infotact.shadowbase.controller;

import com.infotact.shadowbase.dto.CdcRowEvent;
import com.infotact.shadowbase.entity.ReplayErrorLog;
import com.infotact.shadowbase.repository.ReplayErrorLogRepository;
import com.infotact.shadowbase.service.CdcReplayConsumer;
import com.infotact.shadowbase.service.DynamicSqlGeneratorService;
import com.infotact.shadowbase.service.ReplayStreamService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/replay")
@CrossOrigin(origins = {"http://localhost:5173", "http://127.0.0.1:5173"}, allowCredentials = "true")
@Tag(name = "Traffic Replay & SSE Stream", description = "Endpoints for live Server-Sent Events (SSE) replay log streaming, DML previews, and persisted SQL error logs")
@Slf4j
public class ReplayController {

    private final ReplayStreamService replayStreamService;
    private final CdcReplayConsumer cdcReplayConsumer;
    private final DynamicSqlGeneratorService sqlGeneratorService;
    private final ReplayErrorLogRepository replayErrorLogRepository;

    @Autowired
    public ReplayController(
            ReplayStreamService replayStreamService,
            CdcReplayConsumer cdcReplayConsumer,
            DynamicSqlGeneratorService sqlGeneratorService,
            ReplayErrorLogRepository replayErrorLogRepository) {
        this.replayStreamService = replayStreamService;
        this.cdcReplayConsumer = cdcReplayConsumer;
        this.sqlGeneratorService = sqlGeneratorService;
        this.replayErrorLogRepository = replayErrorLogRepository;
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Subscribe to real-time replay SSE stream",
               description = "Opens a persistent Server-Sent Events (SSE) channel streaming live CDC SQL generation events and replay errors.")
    @ApiResponse(responseCode = "200", description = "SSE event stream established")
    public SseEmitter streamReplayEvents() {
        log.info("REST: New client subscribing to /api/v1/replay/stream");
        return replayStreamService.subscribe();
    }

    @GetMapping("/preview")
    @Operation(summary = "Preview dynamically generated SQL statements",
               description = "Returns the most recent consumed Kafka CDC events along with their dynamically synthesized MySQL DML statements.")
    @ApiResponse(responseCode = "200", description = "List of generated SQL replay previews")
    public ResponseEntity<List<Map<String, Object>>> previewGeneratedSql() {
        List<CdcRowEvent> rowEvents = cdcReplayConsumer.getRecentRowEvents();
        List<Map<String, Object>> previews = new ArrayList<>();

        for (CdcRowEvent ev : rowEvents) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("topic", ev.getTopic());
            item.put("table", ev.getTable());
            item.put("op", ev.getOperation());
            item.put("offset", ev.getOffset());
            item.put("generatedSql", sqlGeneratorService.generateSql(ev).orElse("-- Unsupported or empty payload"));
            previews.add(item);
        }
        return ResponseEntity.ok(previews);
    }

    @GetMapping("/errors")
    @Operation(summary = "Fetch latest persisted SQL replay errors",
               description = "Retrieves up to 50 recent SQL exception records captured during shadow traffic replay.")
    @ApiResponse(responseCode = "200", description = "List of persisted ReplayErrorLog entries")
    public ResponseEntity<List<ReplayErrorLog>> getLatestReplayErrors() {
        return ResponseEntity.ok(replayErrorLogRepository.findTop50ByOrderByIdDesc());
    }

    @GetMapping("/errors/{sessionId}")
    @Operation(summary = "Fetch persisted SQL replay errors by session",
               description = "Retrieves all SQL exception records persisted for a specific sandbox session ID.")
    @ApiResponse(responseCode = "200", description = "Session-specific persisted ReplayErrorLog entries")
    public ResponseEntity<List<ReplayErrorLog>> getReplayErrorsBySession(
            @Parameter(description = "ID of the sandbox session", required = true)
            @PathVariable Long sessionId) {
        return ResponseEntity.ok(replayErrorLogRepository.findBySessionIdOrderByIdDesc(sessionId));
    }
}
