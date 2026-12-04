package com.infotact.shadowbase.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infotact.shadowbase.dto.CdcRowEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Day 17: Deserializes raw Debezium CDC JSON messages into structured CdcRowEvent objects,
 * extracting operation type, target table name, and column-level before/after payload fields.
 */
@Service
@Slf4j
public class CdcEventDeserializer {

    private static final TypeReference<LinkedHashMap<String, Object>> MAP_TYPE_REF = new TypeReference<>() {};
    private final ObjectMapper objectMapper = new ObjectMapper();

    public Optional<CdcRowEvent> deserialize(String rawJson) {
        return deserialize(rawJson, "unknown", 0, 0L, System.currentTimeMillis());
    }

    public Optional<CdcRowEvent> deserialize(
            String rawJson,
            String topic,
            int partition,
            long offset,
            long recordTimestamp) {

        if (rawJson == null || rawJson.isBlank()) {
            return Optional.empty();
        }

        try {
            JsonNode root = objectMapper.readTree(rawJson);
            if (root == null || root.isNull() || !root.isObject()) {
                return Optional.empty();
            }

            JsonNode payload = root.has("payload") && root.get("payload").isObject()
                    ? root.get("payload")
                    : root;

            if (payload.isNull() || payload.isEmpty()) {
                return Optional.empty();
            }

            String operation = payload.hasNonNull("op") ? payload.get("op").asText("unknown") : "unknown";
            String table = extractTableName(payload, topic);
            long tsMs = payload.hasNonNull("ts_ms")
                    ? payload.get("ts_ms").asLong(recordTimestamp)
                    : (recordTimestamp > 0 ? recordTimestamp : System.currentTimeMillis());

            Map<String, Object> beforeFields = extractFieldMap(payload.get("before"));
            Map<String, Object> afterFields = extractFieldMap(payload.get("after"));

            return Optional.of(CdcRowEvent.builder()
                    .topic(topic)
                    .table(table)
                    .operation(operation)
                    .beforeFields(beforeFields)
                    .afterFields(afterFields)
                    .timestampMs(tsMs)
                    .partition(partition)
                    .offset(offset)
                    .build());

        } catch (Exception ex) {
            log.warn("Failed to deserialize CDC JSON payload from topic [{}] offset [{}]: {}",
                    topic, offset, ex.getMessage());
            return Optional.empty();
        }
    }

    private String extractTableName(JsonNode payload, String topic) {
        JsonNode sourceNode = payload.path("source");
        if (sourceNode.hasNonNull("table")) {
            String sourceTable = sourceNode.get("table").asText();
            if (!sourceTable.isBlank()) {
                return sourceTable;
            }
        }
        if (topic != null && topic.contains(".")) {
            String[] parts = topic.split("\\.");
            return parts[parts.length - 1];
        }
        return "customers";
    }

    private Map<String, Object> extractFieldMap(JsonNode node) {
        if (node == null || node.isNull() || !node.isObject()) {
            return Collections.emptyMap();
        }
        return Collections.unmodifiableMap(objectMapper.convertValue(node, MAP_TYPE_REF));
    }
}
