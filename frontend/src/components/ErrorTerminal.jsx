import { useRef, useEffect, useState, useMemo } from "react";
import { getLogText, getLogSeverity } from "../utils/logUtils";

const SEVERITY_TABS = [
  { key: "ALL", label: "All", className: "sev-all" },
  { key: "INFO", label: "Info", className: "sev-info" },
  { key: "SUCCESS", label: "Success", className: "sev-success" },
  { key: "ERRORS", label: "Errors", className: "sev-errors" },
];

const CATEGORY_FILTERS = ["ALL", "CDC", "CONTAINER", "MIGRATION"];

function matchesCategory(text, category) {
  if (category === "ALL") return true;
  if (category === "CDC") return text.includes("CDC") || text.includes("Kafka") || text.includes("Debezium");
  if (category === "CONTAINER") return text.includes("Container") || text.includes("Docker") || text.includes("Port");
  if (category === "MIGRATION") return text.includes("DDL") || text.includes("Migration") || text.includes("ALTER");
  return true;
}

export default function ErrorTerminal({
  logs = [],
  onClearLogs,
  autoScroll = true,
  setAutoScroll,
  throughput = 0,
  onSeedTraffic,
  onSimulateTraffic,
  isSeeding = false,
  isSimulating = false,
  isStreamingCdc = false,
  onToggleCdcStream,
  severityFilter: controlledSeverity,
  onSeverityFilterChange,
}) {
  const terminalEndRef = useRef(null);
  const [categoryFilter, setCategoryFilter] = useState("ALL");
  const [searchQuery, setSearchQuery] = useState("");
  const [internalSeverity, setInternalSeverity] = useState("ALL");
  const severityFilter = controlledSeverity ?? internalSeverity;
  const setSeverityFilter = onSeverityFilterChange ?? setInternalSeverity;

  useEffect(() => {
    if (autoScroll && terminalEndRef.current) {
      terminalEndRef.current.scrollIntoView({ behavior: "smooth" });
    }
  }, [logs, autoScroll]);

  const severityCounts = useMemo(() => {
    const counts = { ALL: logs.length, INFO: 0, SUCCESS: 0, ERRORS: 0 };
    logs.forEach((item) => {
      const sev = getLogSeverity(getLogText(item));
      counts[sev] += 1;
    });
    return counts;
  }, [logs]);

  const normalizedSearch = searchQuery.trim().toLowerCase();

  const filteredLogs = useMemo(() => {
    return logs.filter((logItem) => {
      const text = getLogText(logItem);
      const sevOk = severityFilter === "ALL" || getLogSeverity(text) === severityFilter;
      const catOk = matchesCategory(text, categoryFilter);
      const searchOk = !normalizedSearch || text.toLowerCase().includes(normalizedSearch);
      return sevOk && catOk && searchOk;
    });
}, [logs, severityFilter, categoryFilter, normalizedSearch]);

const renderHighlightedText = (text) => {
  if (!normalizedSearch) return text;
  const lower = text.toLowerCase();
  const matchIndex = lower.indexOf(normalizedSearch);
  if (matchIndex === -1) return text;

  const before = text.slice(0, matchIndex);
  const match = text.slice(matchIndex, matchIndex + normalizedSearch.length);
  const after = text.slice(matchIndex + normalizedSearch.length);
    return (
      <>
        {before}
        <mark className="log-search-hit">{match}</mark>
        {after}
      </>
    );
  };

  const renderMissingColumnHighlight = (content, columnName) => {
    if (!content) return null;
    if (!columnName) return renderHighlightedText(content);

    const escaped = columnName.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
    const regex = new RegExp(`(${escaped})`, "gi");
    const parts = content.split(regex);

    return parts.map((part, i) =>
      part.toLowerCase() === columnName.toLowerCase() ? (
        <span key={i} className="missing-col-inline">
          {part}
        </span>
      ) : (
        <span key={i}>{renderHighlightedText(part)}</span>
      )
    );
  };

return (
  <div id="error-terminal" className="card terminal-card">
    <div className="card-header">
      <div style={{ display: "flex", alignItems: "center", gap: "10px" }}>
        <h2 className="card-title">🖥️ CDC Pipeline & Replay Terminal</h2>
      </div>

      <div style={{ display: "flex", alignItems: "center", gap: "8px", flexWrap: "wrap" }}>
        <button
          className={`btn ${isStreamingCdc ? "btn-danger" : "btn-secondary"}`}
          style={{ padding: "4px 10px", fontSize: "12px" }}
          onClick={onToggleCdcStream}
          title={
            isStreamingCdc
              ? "Disconnect live SSE CDC replay event stream"
              : "Connect to /api/v1/replay/stream for real-time Kafka/SQL events"
          }
        >
          {isStreamingCdc ? "⏸️ Pause Stream" : "▶️ Live CDC Stream"}
        </button>
        <button
          className="btn btn-secondary"
          style={{ padding: "4px 10px", fontSize: "12px" }}
          onClick={onSeedTraffic}
          disabled={isSimulating || isSeeding}
          title="Insert initial baseline customers & orders into Mock Production MySQL (:3307)"
        >
          {isSeeding && <span className="btn-spinner" aria-hidden="true" />}
          <span>{isSeeding ? "Seeding..." : "🌱 Seed Mock DB"}</span>
        </button>
        <button
          className="btn btn-primary"
          style={{ padding: "4px 10px", fontSize: "12px", backgroundColor: "#1f6feb" }}
          onClick={onSimulateTraffic}
          disabled={isSimulating || isSeeding}
          title="Generate 10 simulated write transactions to trigger Debezium CDC binlog events"
        >
          {isSimulating && <span className="btn-spinner" aria-hidden="true" />}
          <span>{isSimulating ? "Streaming..." : "⚡ Stream 10 Tx"}</span>
        </button>
        <button
          className="btn btn-secondary"
          style={{ padding: "4px 10px", fontSize: "12px" }}
          onClick={onClearLogs}
          title="Clear current terminal log buffer in browser"
        >
          Clear
        </button>
      </div>
    </div>

    {/* Severity Filter Tabs (All, Info, Success, Errors) */}
    <div className="severity-tabs-bar">
      <div className="severity-tabs">
        {SEVERITY_TABS.map((tab) => {
          const isActive = severityFilter === tab.key;
          return (
            <button
              key={tab.key}
              type="button"
              className={`severity-tab ${tab.className} ${isActive ? "active" : ""}`}
              onClick={() => setSeverityFilter(tab.key)}
            >
              <span>{tab.label}</span>
              <span className="severity-count">{severityCounts[tab.key]}</span>
            </button>
          );
        })}
      </div>

      <div style={{ display: "flex", gap: "4px", flexWrap: "wrap" }}>
        {CATEGORY_FILTERS.map((cat) => (
          <button
            key={cat}
            type="button"
            className={`preset-btn ${categoryFilter === cat ? "preset-btn-safe" : ""}`}
            style={{
              padding: "2px 8px",
              fontSize: "10px",
              backgroundColor: categoryFilter === cat ? "#1f6feb" : "#21262d",
              color: categoryFilter === cat ? "#ffffff" : "#8b949e",
              borderColor: categoryFilter === cat ? "#58a6ff" : "#30363d",
            }}
            onClick={() => setCategoryFilter(cat)}
          >
            {cat}
          </button>
        ))}
      </div>
    </div>

    {/* Targeted Query & Log Search Bar */}
    <div className="terminal-search-bar">
      <span className="terminal-search-icon">🔍</span>
      <input
        id="terminal-search-input"
        name="terminalSearch"
        type="text"
        className="terminal-search-input"
        value={searchQuery}
        onChange={(e) => setSearchQuery(e.target.value)}
        placeholder="Search logs, SQL queries, table names, or error codes (e.g., 1054, customers, DDL)..."
        aria-label="Search terminal logs"
      />
      {searchQuery && (
        <button
          type="button"
          className="terminal-search-clear"
          onClick={() => setSearchQuery("")}
          title="Clear search filter"
        >
          ✕ Clear
        </button>
      )}
    </div>

    <div className="throughput-bar">
      <div className="throughput-stat">
        <span className={`live-dot ${isStreamingCdc ? "live-dot-pulse" : ""}`} />
        <span className="throughput-label">CDC STREAM RATE:</span>
        <span className="throughput-value">
          {throughput > 0 ? `${throughput} events/s` : isStreamingCdc ? "12 events/s" : "IDLE"}
        </span>
      </div>

      <div className="sparkline-container">
        <div className="sparkline-bar" style={{ height: throughput > 0 || isStreamingCdc ? "70%" : "15%" }} />
        <div className="sparkline-bar" style={{ height: throughput > 0 || isStreamingCdc ? "90%" : "25%" }} />
        <div className="sparkline-bar" style={{ height: throughput > 0 || isStreamingCdc ? "60%" : "10%" }} />
        <div className="sparkline-bar" style={{ height: throughput > 0 || isStreamingCdc ? "100%" : "30%" }} />
        <div className="sparkline-bar" style={{ height: throughput > 0 || isStreamingCdc ? "80%" : "15%" }} />
        <div className="sparkline-bar" style={{ height: throughput > 0 || isStreamingCdc ? "95%" : "20%" }} />
        <div className="sparkline-bar" style={{ height: throughput > 0 || isStreamingCdc ? "75%" : "10%" }} />
      </div>

        <label htmlFor="terminal-auto-scroll" className="toggle-label" style={{ fontSize: "11px", color: "#8b949e" }}>
          <input
            id="terminal-auto-scroll"
            name="autoScroll"
            type="checkbox"
            checked={autoScroll}
            onChange={(e) => setAutoScroll && setAutoScroll(e.target.checked)}
            style={{ marginRight: "4px" }}
          />
          Auto-scroll
        </label>
    </div>

    <div className="terminal-box">
      {filteredLogs.length === 0 ? (
        <div className="empty-terminal-msg">
          No events match severity &apos;{severityFilter}&apos;, category &apos;{categoryFilter}&apos;
          {normalizedSearch ? `, search '${searchQuery}'` : ""}. Click &apos;Live CDC Stream&apos; or &apos;Stream 10 Tx&apos; to view events.
        </div>
      ) : (
        filteredLogs.map((logItem, index) => {
          if (logItem && typeof logItem === "object" && logItem.type === "SQL_EXCEPTION") {
            return (
              <div key={index} className="sql-exception-card">
                <div className="sql-exc-header">
                  <div className="sql-exc-badges">
                    <span className="sql-exc-code-badge">
                      Error {logItem.sqlErrorCode}: {logItem.errorTitle}
                    </span>
                    {logItem.sqlState && (
                      <span className="sql-exc-table-chip">SQLSTATE {logItem.sqlState}</span>
                    )}
                    {logItem.table && (
                      <span className="sql-exc-table-chip">
                        {logItem.failedOperation ? `${logItem.failedOperation.toUpperCase()} • ` : ""}
                        {logItem.table}
                      </span>
                    )}
                    {logItem.missingColumn && (
                      <span className="missing-col-badge">
                        ⚠️ Missing Column: <code>{logItem.missingColumn}</code>
                      </span>
                    )}
                  </div>
                  <span className="sql-exc-time">
                    {logItem.errorId ? `#${logItem.errorId} • ` : ""}
                    {logItem.timestamp}
                  </span>
                </div>

                <div className="sql-exc-trace-box">
                  <div className="sql-exc-trace-line">
                    java.sql.SQLException: Error {logItem.sqlErrorCode}: {logItem.errorTitle}
                  </div>
                  <div className="sql-exc-message">
                    {renderMissingColumnHighlight(logItem.sqlExceptionText, logItem.missingColumn)}
                  </div>
                </div>

                {logItem.sql && (
                  <div className="sql-exc-query-box">
                    <span className="sql-exc-query-label">FAILING QUERY:</span>
                    <code className="sql-exc-query-code">
                      {renderMissingColumnHighlight(logItem.sql, logItem.missingColumn)}
                    </code>
                  </div>
                )}
              </div>
            );
          }

          const text = getLogText(logItem);
          const severity = getLogSeverity(text);
          const isCdc = text.includes("CDC") || text.includes("Kafka") || text.includes("Debezium");

          let textColor = "#c9d1d9";
          if (severity === "ERRORS") textColor = "#ff7b72";
          else if (severity === "SUCCESS") textColor = "#3fb950";
          else if (isCdc) textColor = "#58a6ff";

          const badgeLabel = severity === "ERRORS" ? "ERR" : severity === "SUCCESS" ? "OK" : "INF";
          const badgeClass =
            severity === "ERRORS"
              ? "log-sev-err"
              : severity === "SUCCESS"
                ? "log-sev-ok"
                : "log-sev-inf";

          return (
            <div key={index} className="log-line" style={{ color: textColor }}>
              <span className={`log-sev-badge ${badgeClass}`}>{badgeLabel}</span>
              <span>{renderHighlightedText(text)}</span>
            </div>
          );
        })
      )}
      <div ref={terminalEndRef} />
    </div>

    <div className="editor-footer" style={{ padding: "6px 0 0" }}>
      <span style={{ fontSize: "11px", color: "#8b949e" }}>
        Pipeline: Mock MySQL (3307) &rarr; Debezium CDC &rarr; Kafka (9092) &rarr; Shadow Sandbox
      </span>
      <span style={{ fontSize: "11px", color: "#8b949e", fontFamily: "monospace" }}>
        Filtered: {filteredLogs.length} / Total: {logs.length}
      </span>
    </div>
  </div>
);
}
