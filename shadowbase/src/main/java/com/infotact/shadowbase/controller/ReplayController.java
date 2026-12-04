package com.infotact.shadowbase.controller;

import com.infotact.shadowbase.dto.CdcRowEvent;
import com.infotact.shadowbase.service.CdcReplayConsumer;
import com.infotact.shadowbase.service.DynamicSqlGeneratorService;
import com.infotact.shadowbase.service.ReplayStreamService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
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
@Tag(name = "Traffic Replay & SSE Stream", description = "Endpoints for live Server-Sent Events (SSE) replay log streaming and generated DML previews")
@Slf4j
public class ReplayController {

    private final ReplayStreamService replayStreamService;
    private final CdcReplayConsumer cdcReplayConsumer;
    private final DynamicSqlGeneratorService sqlGeneratorService;

    @Autowired
    public ReplayController(
            ReplayStreamService replayStreamService,
            CdcReplayConsumer cdcReplayConsumer,
            DynamicSqlGeneratorService sqlGeneratorService) {
        this.replayStreamService = replayStreamService;
        this.cdcReplayConsumer = cdcReplayConsumer;
        this.sqlGeneratorService = sqlGeneratorService;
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
}
