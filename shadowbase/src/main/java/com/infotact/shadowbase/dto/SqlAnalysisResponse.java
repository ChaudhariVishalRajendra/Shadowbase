package com.infotact.shadowbase.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Structured response from JSqlParser Abstract Syntax Tree (AST) migration inspection.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SqlAnalysisResponse {

    private boolean validSyntax;
    private String riskLevel;
    private String statementType;
    private String targetTable;
    private List<String> affectedColumns;
    private List<AstWarning> warnings;
    private String syntaxError;
    private boolean activeTrafficAffected;
    private long activeTrafficEventCount;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AstWarning {
        private String level;
        private String title;
        private String message;
        private String targetColumn;
        private boolean activeTraffic;
    }
}
