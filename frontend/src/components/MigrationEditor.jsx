import { useMemo, useState, useEffect } from "react";
import { analyzeMigrationSql, exportValidatedMigrationSql } from "../services/api";

export default function MigrationEditor({
  sqlScript = "-- DDL Migration Script\nALTER TABLE customers ADD COLUMN status VARCHAR(20) DEFAULT 'ACTIVE';",
  setSqlScript,
  sandboxStatus = "IDLE",
  mappedPort = null,
  sessionId = null,
  onExecuteMigration,
  isExecuting = false,
  executionResult = null,
}) {
  const isRunning = sandboxStatus === "RUNNING";
  const [backendAst, setBackendAst] = useState(null);
  const [confirmPending, setConfirmPending] = useState(false);
  const [liveElapsedMs, setLiveElapsedMs] = useState(0);
  const [isExporting, setIsExporting] = useState(false);
  const [exportFeedback, setExportFeedback] = useState(null);

  const presets = [
    {
      label: "Safe: Add Column",
      risk: "LOW",
      sql: "-- Safe Additive Migration\nALTER TABLE customers ADD COLUMN phone_number VARCHAR(20) NULL;",
    },
    {
      label: "Dangerous: Drop Column",
      risk: "HIGH",
      sql: "-- BREAKING CHANGE (Simulate Failure)\nALTER TABLE customers DROP COLUMN last_name;",
    },
    {
      label: "Performance: Create Index",
      risk: "LOW",
      sql: "-- Performance Optimization Index\nCREATE INDEX idx_customers_email ON customers(email);",
    },
    {
      label: "Dangerous: Rename Column",
      risk: "HIGH",
      sql: "-- RISKY CHANGE (Column Rename)\nALTER TABLE customers RENAME COLUMN email TO customer_email;",
    },
  ];

  useEffect(() => {
    let active = true;
    const timer = setTimeout(async () => {
      try {
        const res = await analyzeMigrationSql(sqlScript, sessionId);
        if (active && res) {
          setBackendAst({ ...res, source: "JSqlParser AST" });
        }
      } catch {
        if (active) {
          setBackendAst(null);
        }
      }
    }, 300);

    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [sqlScript, sessionId]);

  useEffect(() => {
    if (!isExecuting) return undefined;
    const startedAt = performance.now();
    const timer = setInterval(() => {
      setLiveElapsedMs(Math.max(1, Math.round(performance.now() - startedAt)));
    }, 40);
    return () => clearInterval(timer);
  }, [isExecuting]);

  const fallbackWarnings = useMemo(() => {
    if (!sqlScript) return [];
    const lower = sqlScript.toLowerCase();
    const list = [];

    if (lower.includes("drop column")) {
      list.push({
        level: "CRITICAL",
        title: "High-Risk Operation: DROP COLUMN",
        message:
          "Dropping a column will immediately cause inflight SELECT/INSERT queries relying on this field to fail with 'Unknown column' error.",
      });
    }
    if (lower.includes("drop table")) {
      list.push({
        level: "CRITICAL",
        title: "Dangerous Operation: DROP TABLE",
        message:
          "Dropping a table breaks all queries referencing this relation and invalidates foreign key constraints.",
      });
    }
    if (lower.includes("rename column")) {
      list.push({
        level: "WARNING",
        title: "Breaking Schema Change: RENAME COLUMN",
        message:
          "Renaming a column without a dual-write phase breaks backward compatibility with active application traffic.",
      });
    }
    return list;
  }, [sqlScript]);

  const astWarnings = useMemo(() => {
    if (backendAst) {
      return backendAst.warnings || [];
    }
    return fallbackWarnings;
  }, [backendAst, fallbackWarnings]);

  const hasCriticalRisk = useMemo(
    () =>
      astWarnings.some((w) => w.level === "CRITICAL" || w.activeTraffic) ||
      backendAst?.activeTrafficAffected,
    [astWarnings, backendAst]
  );

  const isSafeStatement =
    sqlScript &&
    sqlScript.trim().length > 0 &&
    astWarnings.length === 0 &&
    (!backendAst || backendAst.validSyntax);

  const lineNumbers = useMemo(() => {
    const count = (sqlScript || "").split("\n").length;
    return Array.from({ length: Math.max(count, 6) }, (_, i) => i + 1);
  }, [sqlScript]);

  const handleScriptChange = (nextSql) => {
    setConfirmPending(false);
    setExportFeedback(null);
    setSqlScript(nextSql);
  };

  const handleApplyClick = () => {
    if (hasCriticalRisk && !confirmPending) {
      setConfirmPending(true);
      return;
    }
    setConfirmPending(false);
    setLiveElapsedMs(0);
    onExecuteMigration();
  };

  const triggerFileDownload = (blob, filename) => {
    const url = URL.createObjectURL(blob);
    const link = document.createElement("a");
    link.href = url;
    link.download = filename;
    link.click();
    URL.revokeObjectURL(url);
  };

  const handleExportScript = async () => {
    if (!sqlScript || !sqlScript.trim()) {
      setExportFeedback({ type: "error", message: "Enter a SQL script before downloading." });
      return;
    }
    setIsExporting(true);
    try {
      const { blob, filename, riskLevel } = await exportValidatedMigrationSql(sqlScript, sessionId);
      triggerFileDownload(blob, filename);
      setExportFeedback({
        type: "success",
        message: `Downloaded ${filename}${riskLevel ? ` (${riskLevel} risk)` : ""}`,
      });
    } catch (err) {
      if (err.statusCode && err.statusCode >= 400 && err.statusCode < 500) {
        setExportFeedback({ type: "error", message: err.message });
      } else {
        const fallbackFilename = `shadowbase_migration_${Date.now()}.sql`;
        const fallbackBlob = new Blob([sqlScript], { type: "application/sql;charset=utf-8" });
        triggerFileDownload(fallbackBlob, fallbackFilename);
        setExportFeedback({
          type: "warning",
          message: `Backend offline — downloaded local draft (${fallbackFilename})`,
        });
      }
    } finally {
      setIsExporting(false);
    }
  };

  return (
    <div className="card editor-card">
      <div className="card-header">
        <div style={{ display: "flex", alignItems: "center", gap: "10px", flexWrap: "wrap" }}>
          <h2 className="card-title">📝 Monaco SQL Migration Editor</h2>
          {isExecuting ? (
            <span className="exec-timer-pill">⏱ Running: {liveElapsedMs}ms</span>
          ) : executionResult ? (
            <span
              className={`exec-result-badge ${
                executionResult.status === "APPLIED"
                  ? "exec-result-badge-success"
                  : "exec-result-badge-failed"
              }`}
            >
              {executionResult.status === "APPLIED"
                ? `✓ Applied in ${executionResult.executionTimeMs ?? 0}ms`
                : `✗ Failed${
                    typeof executionResult.executionTimeMs === "number"
                      ? ` in ${executionResult.executionTimeMs}ms`
                      : ""
                  }`}
            </span>
          ) : null}
        </div>

        <div style={{ display: "flex", gap: "8px" }}>
          <button
            className="btn btn-secondary"
            style={{ padding: "4px 10px", fontSize: "12px" }}
            onClick={() => handleScriptChange("-- Enter your migration SQL\n")}
            title="Clear current SQL draft and dismiss warnings"
          >
            Clear
          </button>
          <button
            className="btn btn-secondary"
            style={{ padding: "4px 10px", fontSize: "12px" }}
            onClick={handleExportScript}
            disabled={isExporting || !sqlScript?.trim()}
            title="Validate SQL via JSqlParser and export a formatted .sql migration script"
          >
            {isExporting && <span className="btn-spinner" aria-hidden="true" />}
            <span>{isExporting ? "Validating..." : "💾 Export .sql"}</span>
          </button>
          <button
            className="btn btn-primary"
            style={{
              padding: "4px 14px",
              fontSize: "12px",
              backgroundColor: hasCriticalRisk ? "#b5690b" : "#238636",
            }}
            onClick={handleApplyClick}
            disabled={!isRunning || isExecuting}
            title={
              !isRunning
                ? "Launch Sandbox Container first to enable DDL execution"
                : hasCriticalRisk
                  ? "Requires confirmation due to CRITICAL or active-traffic AST warning"
                  : "Execute SQL statements against the active MySQL shadow container"
            }
          >
            {isExecuting && <span className="btn-spinner" aria-hidden="true" />}
            <span>
              {isExecuting
                ? `Executing (${liveElapsedMs}ms)...`
                : hasCriticalRisk
                  ? "⚠️ Execute Risky DDL"
                  : "⚡ Execute on Sandbox"}
            </span>
          </button>
        </div>
      </div>

      {confirmPending && (
        <div className="ast-confirm-bar">
          <span>
            ⚠️ <strong>Destructive / Active-Traffic DDL Detected:</strong> Confirm applying this migration onto the shadow MySQL container?
          </span>
          <div style={{ display: "flex", gap: "6px" }}>
            <button
              type="button"
              className="btn btn-danger"
              style={{ padding: "3px 10px", fontSize: "11px" }}
              onClick={handleApplyClick}
            >
              ✅ Confirm Apply
            </button>
            <button
              type="button"
              className="btn btn-secondary"
              style={{ padding: "3px 10px", fontSize: "11px" }}
              onClick={() => setConfirmPending(false)}
            >
              Cancel
            </button>
          </div>
        </div>
      )}

      <div className="presets-bar">
        <span className="presets-label">Quick Templates:</span>
        <div className="presets-group">
          {presets.map((preset, idx) => (
            <button
              key={idx}
              className={`preset-btn ${preset.risk === "HIGH" ? "preset-btn-danger" : "preset-btn-safe"}`}
              onClick={() => handleScriptChange(preset.sql)}
            >
              {preset.label}
            </button>
          ))}
        </div>
      </div>

      {astWarnings.length > 0 ? (
        <div className="ast-alerts-stack">
          {astWarnings.map((warning, idx) => {
            const isCritical = warning.level === "CRITICAL";
            return (
              <div
                key={idx}
                className={`ast-alert-box ${isCritical ? "ast-amber-critical" : "ast-amber-warning"}`}
              >
                <div className="ast-alert-header">
                  <div className="ast-alert-title-row">
                    <span className="ast-alert-icon">{isCritical ? "⚠️" : "⚡"}</span>
                    <span className={`ast-risk-pill ${isCritical ? "risk-critical" : "risk-warning"}`}>
                      {warning.level || "WARNING"}
                    </span>
                    {warning.activeTraffic && (
                      <span className="ast-traffic-pill">📡 LIVE TRAFFIC</span>
                    )}
                    <strong className="ast-alert-heading">{warning.title}</strong>
                  </div>
                  <div className="ast-meta-chips">
                    {backendAst?.targetTable && (
                      <span className="ast-meta-chip">table: {backendAst.targetTable}</span>
                    )}
                    {warning.targetColumn && (
                      <span className="ast-meta-chip ast-meta-col">col: {warning.targetColumn}</span>
                    )}
                  </div>
                </div>
                <p className="ast-alert-message">{warning.message}</p>
              </div>
            );
          })}
        </div>
      ) : (
        isSafeStatement && (
          <div className="ast-safe-strip">
            <span>✅</span>
            <span>
              <strong>Pre-Flight AST Check Passed:</strong> Non-breaking schema statement
              {backendAst?.statementType ? ` (${backendAst.statementType})` : ""}.
            </span>
          </div>
        )
      )}

      <div className="monaco-container">
        <div className="monaco-gutter">
          {lineNumbers.map((num) => (
            <div key={num} className="monaco-line-num">
              {num}
            </div>
          ))}
        </div>

        <textarea
          id="sql-migration-textarea"
          name="sqlMigrationScript"
          aria-label="SQL Migration Script"
          className="monaco-textarea"
          value={sqlScript}
          onChange={(e) => handleScriptChange(e.target.value)}
          placeholder="-- Write your SQL DDL migration statements here..."
          spellCheck="false"
        />
      </div>

      {executionResult && (
        <div
          className={`ast-banner ${executionResult.status === "APPLIED" ? "ast-applied" : "ast-danger"}`}
          style={{
            backgroundColor:
              executionResult.status === "APPLIED" ? "rgba(46, 160, 67, 0.15)" : "rgba(248, 81, 73, 0.15)",
            borderColor:
              executionResult.status === "APPLIED" ? "rgba(46, 160, 67, 0.4)" : "rgba(248, 81, 73, 0.4)",
          }}
        >
          <div className="ast-icon">
            {executionResult.status === "APPLIED" ? "✅" : "❌"}
          </div>
          <div>
            <div className="exec-meta-row">
              <strong>
                {executionResult.status === "APPLIED"
                  ? "Migration Applied Successfully"
                  : "Migration Execution Failed"}
              </strong>
              <span
                className={`exec-result-badge ${
                  executionResult.status === "APPLIED"
                    ? "exec-result-badge-success"
                    : "exec-result-badge-failed"
                }`}
              >
                {executionResult.status === "APPLIED"
                  ? `Applied in ${executionResult.executionTimeMs ?? 0}ms`
                  : `Failed in ${executionResult.executionTimeMs ?? 0}ms`}
              </span>
              {typeof executionResult.statementsExecuted === "number" && (
                <span className="exec-meta-chip">
                  {executionResult.statementsExecuted}{" "}
                  {executionResult.statementsExecuted === 1 ? "stmt" : "stmts"}
                </span>
              )}
              {executionResult.targetPort && (
                <span className="exec-meta-chip">port: {executionResult.targetPort}</span>
              )}
            </div>
            <p style={{ margin: "4px 0 0", fontSize: "12px" }}>
              {executionResult.errorMessage || "DDL committed to shadow MySQL container. Schema state updated."}
            </p>
            {executionResult.warnings && executionResult.warnings.length > 0 && (
              <p style={{ margin: "4px 0 0", fontSize: "11px", color: "#f2cc60" }}>
                ⚠️ Post-apply advisory: {executionResult.warnings[0]}
              </p>
            )}
          </div>
        </div>
      )}

      {exportFeedback && (
        <div className={`export-feedback-strip export-feedback-${exportFeedback.type}`}>
          <span>
            {exportFeedback.type === "success"
              ? "✅"
              : exportFeedback.type === "error"
                ? "❌"
                : "⚠️"}
          </span>
          <span>{exportFeedback.message}</span>
        </div>
      )}

      <div className="editor-footer">
        <div className="editor-footer-meta">
          <span style={{ fontSize: "12px", color: isRunning ? "#3fb950" : "#8b949e" }}>
            🎯 Target: {isRunning ? `Ephemeral MySQL (Port ${mappedPort})` : "Awaiting Sandbox Launch"}
          </span>
          <span style={{ fontSize: "11px", color: "#8b949e" }}>
            {backendAst
              ? `AST: JSqlParser (${backendAst.statementType}${backendAst.targetTable ? ` • ${backendAst.targetTable}` : ""})`
              : "Syntax: MySQL 8.0 DDL • Safety Parser Active"}
          </span>
        </div>

        <button
          id="download-sql-script-btn"
          type="button"
          className="btn btn-download-sql"
          onClick={handleExportScript}
          disabled={isExporting || !sqlScript?.trim()}
          title="Validate SQL syntax via JSqlParser and download formatted .sql file"
        >
          {isExporting && <span className="btn-spinner" aria-hidden="true" />}
          <span>{isExporting ? "Validating Script..." : "⬇️ Download .sql Script"}</span>
        </button>
      </div>
    </div>
  );
}
