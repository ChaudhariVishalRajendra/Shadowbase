package com.infotact.shadowbase.service;

import com.infotact.shadowbase.dto.CdcRowEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.regex.Pattern;

/**
 * Day 18: Converts deserialized Debezium CdcRowEvent payloads into executable
 * MySQL DML statements (INSERT, UPDATE, DELETE) for replay onto the shadow container.
 */
@Service
@Slf4j
public class DynamicSqlGeneratorService {

    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("^[a-zA-Z0-9_]+$");

    public Optional<String> generateSql(CdcRowEvent event) {
        if (event == null || event.getTable() == null || !isSafeIdentifier(event.getTable())) {
            return Optional.empty();
        }

        if (event.isCreateOrSnapshot()) {
            return generateInsert(event.getTable(), event.getAfterFields());
        }
        if (event.isUpdate()) {
            return generateUpdate(event.getTable(), event.getBeforeFields(), event.getAfterFields());
        }
        if (event.isDelete()) {
            return generateDelete(event.getTable(), event.getBeforeFields());
        }

        log.debug("Unsupported CDC operation [{}] for table [{}]", event.getOperation(), event.getTable());
        return Optional.empty();
    }

    private Optional<String> generateInsert(String table, Map<String, Object> afterFields) {
        if (afterFields == null || afterFields.isEmpty()) {
            return Optional.empty();
        }

        StringJoiner columns = new StringJoiner(", ");
        StringJoiner values = new StringJoiner(", ");

        for (Map.Entry<String, Object> entry : afterFields.entrySet()) {
            String col = entry.getKey();
            if (!isSafeIdentifier(col)) {
                continue;
            }
            columns.add(col);
            values.add(formatSqlLiteral(entry.getValue()));
        }

        if (columns.length() == 0) {
            return Optional.empty();
        }

        return Optional.of(String.format("INSERT INTO %s (%s) VALUES (%s);", table, columns, values));
    }

    private Optional<String> generateUpdate(
            String table,
            Map<String, Object> beforeFields,
            Map<String, Object> afterFields) {

        if (afterFields == null || afterFields.isEmpty()) {
            return Optional.empty();
        }

        StringJoiner setClause = new StringJoiner(", ");
        for (Map.Entry<String, Object> entry : afterFields.entrySet()) {
            String col = entry.getKey();
            if (!isSafeIdentifier(col) || "id".equalsIgnoreCase(col)) {
                continue;
            }
            setClause.add(col + " = " + formatSqlLiteral(entry.getValue()));
        }

        if (setClause.length() == 0) {
            return Optional.empty();
        }

        String whereClause = buildWhereClause(beforeFields, afterFields);
        if (whereClause.isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(String.format("UPDATE %s SET %s WHERE %s;", table, setClause, whereClause));
    }

    private Optional<String> generateDelete(String table, Map<String, Object> beforeFields) {
        if (beforeFields == null || beforeFields.isEmpty()) {
            return Optional.empty();
        }

        String whereClause = buildWhereClause(beforeFields, null);
        if (whereClause.isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(String.format("DELETE FROM %s WHERE %s;", table, whereClause));
    }

    private String buildWhereClause(Map<String, Object> beforeFields, Map<String, Object> afterFields) {
        Object idVal = beforeFields != null && beforeFields.containsKey("id")
                ? beforeFields.get("id")
                : (afterFields != null ? afterFields.get("id") : null);

        if (idVal != null) {
            return "id = " + formatSqlLiteral(idVal);
        }

        if (beforeFields == null || beforeFields.isEmpty()) {
            return "";
        }

        StringJoiner predicates = new StringJoiner(" AND ");
        for (Map.Entry<String, Object> entry : beforeFields.entrySet()) {
            if (!isSafeIdentifier(entry.getKey())) {
                continue;
            }
            if (entry.getValue() == null) {
                predicates.add(entry.getKey() + " IS NULL");
            } else {
                predicates.add(entry.getKey() + " = " + formatSqlLiteral(entry.getValue()));
            }
        }
        return predicates.toString();
    }

    private boolean isSafeIdentifier(String identifier) {
        return identifier != null && SAFE_IDENTIFIER.matcher(identifier).matches();
    }

    private String formatSqlLiteral(Object value) {
        if (value == null) {
            return "NULL";
        }
        if (value instanceof Number) {
            return value.toString();
        }
        if (value instanceof Boolean boolVal) {
            return boolVal ? "TRUE" : "FALSE";
        }
        String escaped = value.toString()
                .replace("\\", "\\\\")
                .replace("'", "''")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
        return "'" + escaped + "'";
    }
}
