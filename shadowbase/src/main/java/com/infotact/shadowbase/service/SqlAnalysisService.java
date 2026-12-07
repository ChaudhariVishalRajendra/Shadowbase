package com.infotact.shadowbase.service;

import com.infotact.shadowbase.dto.SqlAnalysisResponse;
import com.infotact.shadowbase.dto.SqlAnalysisResponse.AstWarning;
import lombok.extern.slf4j.Slf4j;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.Statements;
import net.sf.jsqlparser.statement.alter.Alter;
import net.sf.jsqlparser.statement.alter.AlterExpression;
import net.sf.jsqlparser.statement.alter.AlterOperation;
import net.sf.jsqlparser.statement.create.index.CreateIndex;
import net.sf.jsqlparser.statement.delete.Delete;
import net.sf.jsqlparser.statement.drop.Drop;
import net.sf.jsqlparser.statement.truncate.Truncate;
import net.sf.jsqlparser.statement.update.Update;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Abstract Syntax Tree (AST) SQL analysis service powered by JSqlParser.
 * Inspects DDL/DML statements and cross-references live Kafka CDC traffic
 * to flag destructive drops on actively used tables and columns.
 */
@Service
@Slf4j
public class SqlAnalysisService {

    private final CdcReplayConsumer cdcReplayConsumer;

    public SqlAnalysisService() {
        this.cdcReplayConsumer = null;
    }

    @Autowired
    public SqlAnalysisService(CdcReplayConsumer cdcReplayConsumer) {
        this.cdcReplayConsumer = cdcReplayConsumer;
    }

    public SqlAnalysisResponse analyze(String sql) {
        Map<String, Set<String>> activeTraffic = cdcReplayConsumer != null
                ? cdcReplayConsumer.getActiveTrafficColumnsByTable()
                : Collections.emptyMap();
        return analyze(sql, activeTraffic);
    }

    public SqlAnalysisResponse analyze(String sql, Map<String, Set<String>> activeTrafficByTable) {
        if (sql == null || sql.isBlank()) {
            return SqlAnalysisResponse.builder()
                    .validSyntax(true)
                    .riskLevel("LOW")
                    .statementType("EMPTY")
                    .targetTable(null)
                    .affectedColumns(List.of())
                    .warnings(List.of())
                    .activeTrafficAffected(false)
                    .activeTrafficEventCount(0L)
                    .build();
        }

        Map<String, Set<String>> safeTrafficMap = activeTrafficByTable != null
                ? activeTrafficByTable
                : Collections.emptyMap();

        List<AstWarning> warnings = new ArrayList<>();
        Set<String> columns = new LinkedHashSet<>();
        String statementType = "SQL";
        String targetTable = null;
        String riskLevel = "LOW";
        boolean[] trafficFlag = {false};

        try {
            Statements parsed = CCJSqlParserUtil.parseStatements(sql);
            for (Statement astStmt : parsed.getStatements()) {
                if (astStmt instanceof Alter alter) {
                    statementType = "ALTER_TABLE";
                    targetTable = alter.getTable() != null ? alter.getTable().getName() : null;
                    riskLevel = inspectAlterStatement(
                            alter, targetTable, columns, warnings, riskLevel, safeTrafficMap, trafficFlag);
                } else if (astStmt instanceof Drop drop) {
                    String dropKind = drop.getType() != null ? drop.getType().toUpperCase(Locale.ROOT) : "OBJECT";
                    statementType = "DROP_" + dropKind;
                    targetTable = drop.getName() != null ? drop.getName().getName() : null;
                    riskLevel = "CRITICAL";
                    boolean tableActive = isTableReceivingTraffic(targetTable, safeTrafficMap);
                    if (tableActive) {
                        trafficFlag[0] = true;
                    }
                    warnings.add(AstWarning.builder()
                            .level("CRITICAL")
                            .title(tableActive
                                    ? "ACTIVE TRAFFIC COLLISION: " + statementType
                                    : "Dangerous Operation: " + statementType)
                            .activeTraffic(tableActive)
                            .message(tableActive
                                    ? "Table '" + targetTable + "' is actively receiving live CDC traffic! Dropping it will immediately break production queries."
                                    : "Dropping '" + targetTable + "' permanently destroys schema/data and breaks dependent queries and foreign keys.")
                            .build());
                } else if (astStmt instanceof Truncate truncate) {
                    statementType = "TRUNCATE_TABLE";
                    targetTable = truncate.getTable() != null ? truncate.getTable().getName() : null;
                    riskLevel = "CRITICAL";
                    boolean tableActive = isTableReceivingTraffic(targetTable, safeTrafficMap);
                    if (tableActive) {
                        trafficFlag[0] = true;
                    }
                    warnings.add(AstWarning.builder()
                            .level("CRITICAL")
                            .title("Destructive Operation: TRUNCATE TABLE")
                            .activeTraffic(tableActive)
                            .message("Truncating '" + targetTable + "' irreversibly wipes all rows in the table.")
                            .build());
                } else if (astStmt instanceof Update update) {
                    statementType = "UPDATE";
                    Table tbl = update.getTable();
                    targetTable = tbl != null ? tbl.getName() : null;
                    if (update.getWhere() == null) {
                        riskLevel = elevateRisk(riskLevel, "WARNING");
                        warnings.add(AstWarning.builder()
                                .level("WARNING")
                                .title("Unguarded UPDATE (Missing WHERE Clause)")
                                .message("Running UPDATE on '" + targetTable + "' without a WHERE filter modifies every row in the table.")
                                .build());
                    }
                } else if (astStmt instanceof Delete delete) {
                    statementType = "DELETE";
                    targetTable = delete.getTable() != null ? delete.getTable().getName() : null;
                    if (delete.getWhere() == null) {
                        riskLevel = elevateRisk(riskLevel, "WARNING");
                        warnings.add(AstWarning.builder()
                                .level("WARNING")
                                .title("Unguarded DELETE (Missing WHERE Clause)")
                                .message("Running DELETE on '" + targetTable + "' without a WHERE filter deletes all records.")
                                .build());
                    }
                } else if (astStmt instanceof CreateIndex createIndex) {
                    statementType = "CREATE_INDEX";
                    targetTable = createIndex.getTable() != null ? createIndex.getTable().getName() : null;
                    if (createIndex.getIndex() != null && createIndex.getIndex().getColumns() != null) {
                        createIndex.getIndex().getColumns().forEach(colParam -> {
                            if (colParam.getColumnName() != null) {
                                columns.add(colParam.getColumnName());
                            }
                        });
                    }
                } else {
                    statementType = astStmt.getClass().getSimpleName().toUpperCase(Locale.ROOT);
                }
            }

            long eventCount = (targetTable != null && cdcReplayConsumer != null)
                    ? cdcReplayConsumer.countRecentEventsForTable(targetTable)
                    : 0L;

            return SqlAnalysisResponse.builder()
                    .validSyntax(true)
                    .riskLevel(riskLevel)
                    .statementType(statementType)
                    .targetTable(targetTable)
                    .affectedColumns(new ArrayList<>(columns))
                    .warnings(warnings)
                    .activeTrafficAffected(trafficFlag[0])
                    .activeTrafficEventCount(eventCount)
                    .build();

        } catch (JSQLParserException parseEx) {
            String errMsg = parseEx.getMessage() != null
                    ? parseEx.getMessage().split("\\R")[0]
                    : "Invalid SQL syntax";
            warnings.add(AstWarning.builder()
                    .level("WARNING")
                    .title("SQL Syntax Warning (JSqlParser)")
                    .message(errMsg)
                    .build());

            return SqlAnalysisResponse.builder()
                    .validSyntax(false)
                    .riskLevel("WARNING")
                    .statementType("INVALID_SQL")
                    .targetTable(null)
                    .affectedColumns(List.of())
                    .warnings(warnings)
                    .syntaxError(errMsg)
                    .activeTrafficAffected(false)
                    .activeTrafficEventCount(0L)
                    .build();
        }
    }

    public List<String> summarizeRiskMessages(String sql) {
        SqlAnalysisResponse analysis = analyze(sql);
        List<String> summary = new ArrayList<>();
        if (analysis.getWarnings() != null) {
            for (AstWarning w : analysis.getWarnings()) {
                summary.add(w.getTitle() + ": " + w.getMessage());
            }
        }
        return summary;
    }

    private String inspectAlterStatement(
            Alter alter,
            String targetTable,
            Set<String> columns,
            List<AstWarning> warnings,
            String currentRisk,
            Map<String, Set<String>> activeTrafficByTable,
            boolean[] trafficFlag) {

        String riskLevel = currentRisk;
        if (alter.getAlterExpressions() == null) {
            return riskLevel;
        }

        for (AlterExpression expr : alter.getAlterExpressions()) {
            AlterOperation op = expr.getOperation();
            String col = extractAlterColumn(expr);
            if (col != null && !col.isBlank()) {
                columns.add(col);
            }

            boolean colActive = isColumnReceivingTraffic(targetTable, col, activeTrafficByTable);
            String exprUpper = expr.toString().toUpperCase(Locale.ROOT);

            if (op == AlterOperation.DROP || exprUpper.contains("DROP COLUMN")) {
                riskLevel = "CRITICAL";
                if (colActive) {
                    trafficFlag[0] = true;
                }
                warnings.add(AstWarning.builder()
                        .level("CRITICAL")
                        .title(colActive
                                ? "ACTIVE TRAFFIC COLLISION: DROP COLUMN '" + col + "'"
                                : "High-Risk Operation: DROP COLUMN")
                        .targetColumn(col)
                        .activeTraffic(colActive)
                        .message(colActive
                                ? "Column '" + col + "' on table '" + targetTable
                                    + "' is actively receiving live Kafka CDC traffic! Dropping it will immediately break inflight queries with MySQL Error 1054."
                                : "Dropping column '" + (col != null ? col : "unknown")
                                    + "' from table '" + targetTable
                                    + "' will immediately cause inflight SELECT/INSERT queries to fail with 'Unknown column' error.")
                        .build());
            } else if (exprUpper.contains("RENAME COLUMN") || op == AlterOperation.CHANGE) {
                riskLevel = colActive ? "CRITICAL" : elevateRisk(riskLevel, "WARNING");
                if (colActive) {
                    trafficFlag[0] = true;
                }
                warnings.add(AstWarning.builder()
                        .level(colActive ? "CRITICAL" : "WARNING")
                        .title(colActive
                                ? "ACTIVE TRAFFIC COLLISION: RENAME COLUMN '" + col + "'"
                                : "Breaking Schema Change: RENAME / CHANGE COLUMN")
                        .targetColumn(col)
                        .activeTraffic(colActive)
                        .message(colActive
                                ? "Column '" + col + "' on '" + targetTable
                                    + "' is actively present in live CDC payloads! Renaming it without dual-write breaks production traffic."
                                : "Renaming or changing column '" + (col != null ? col : "")
                                    + "' without a dual-write phase breaks backward compatibility with active application traffic.")
                        .build());
            } else if ((op == AlterOperation.ADD || exprUpper.contains("ADD COLUMN"))
                    && exprUpper.contains("NOT NULL")
                    && !exprUpper.contains("DEFAULT")) {
                boolean tableActive = isTableReceivingTraffic(targetTable, activeTrafficByTable);
                riskLevel = elevateRisk(riskLevel, "WARNING");
                if (tableActive) {
                    trafficFlag[0] = true;
                }
                warnings.add(AstWarning.builder()
                        .level("WARNING")
                        .title("Strict Constraint Risk: ADD NOT NULL Without DEFAULT")
                        .targetColumn(col)
                        .activeTraffic(tableActive)
                        .message("Adding NOT NULL column '" + (col != null ? col : "")
                                + "' without a DEFAULT value causes legacy INSERT queries omitting this column to fail (Error 1364).")
                        .build());
            }
        }
        return riskLevel;
    }

    private boolean isTableReceivingTraffic(String table, Map<String, Set<String>> activeTrafficByTable) {
        if (table == null || table.isBlank()) {
            return false;
        }
        return activeTrafficByTable.containsKey(table.toLowerCase(Locale.ROOT));
    }

    private boolean isColumnReceivingTraffic(String table, String column, Map<String, Set<String>> activeTrafficByTable) {
        if (table == null || column == null || table.isBlank() || column.isBlank()) {
            return false;
        }
        Set<String> cols = activeTrafficByTable.get(table.toLowerCase(Locale.ROOT));
        return cols != null && cols.contains(column.toLowerCase(Locale.ROOT));
    }

    private String extractAlterColumn(AlterExpression expr) {
        if (expr.getColumnName() != null && !expr.getColumnName().isBlank()) {
            return expr.getColumnName();
        }
        if (expr.getColDataTypeList() != null && !expr.getColDataTypeList().isEmpty()) {
            return expr.getColDataTypeList().get(0).getColumnName();
        }
        return expr.getColumnOldName();
    }

    private String elevateRisk(String current, String incoming) {
        if ("CRITICAL".equals(current) || "CRITICAL".equals(incoming)) {
            return "CRITICAL";
        }
        if ("WARNING".equals(current) || "WARNING".equals(incoming)) {
            return "WARNING";
        }
        return "LOW";
    }
}
