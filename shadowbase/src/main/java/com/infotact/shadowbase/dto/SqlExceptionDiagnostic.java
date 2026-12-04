package com.infotact.shadowbase.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Structured diagnostic details extracted from a JDBC SQLException during shadow replay.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SqlExceptionDiagnostic {

    private int vendorErrorCode;
    private String sqlState;
    private String errorTitle;
    private String missingColumn;
    private String message;
}
