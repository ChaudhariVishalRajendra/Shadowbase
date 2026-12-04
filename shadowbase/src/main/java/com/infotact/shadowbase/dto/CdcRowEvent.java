package com.infotact.shadowbase.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * Structured representation of a deserialized Debezium CDC row change event,
 * holding extracted operation metadata and before/after column field maps.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CdcRowEvent {

    private String topic;
    private String table;
    private String operation;
    private Map<String, Object> beforeFields;
    private Map<String, Object> afterFields;
    private long timestampMs;
    private int partition;
    private long offset;

    public boolean isDelete() {
        return "d".equalsIgnoreCase(operation);
    }

    public boolean isCreateOrSnapshot() {
        return "c".equalsIgnoreCase(operation) || "r".equalsIgnoreCase(operation);
    }

    public boolean isUpdate() {
        return "u".equalsIgnoreCase(operation);
    }
}
