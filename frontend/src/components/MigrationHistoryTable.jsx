import { useEffect, useMemo, useState } from "react";
import { getMigrationHistory } from "../services/api";

/**
 * MigrationHistoryTable Component
 *
 * Fetches and renders persisted migration_record audit runs directly from the backend,
 * supporting all-sessions or active-session scoping, manual refresh, and script reload.
 */
export default function MigrationHistoryTable({
  sessionId = null,
  refreshTrigger = 0,
  onSelectSql = null,
}) {
  const [records, setRecords] = useState([]);
  const [scope, setScope] = useState("ALL");
  const [isRefreshing, setIsRefreshing] = useState(false);
  const [fetchError, setFetchError] = useState(null);

  const effectiveSessionId = scope === "SESSION" && sessionId ? sessionId : null;

  useEffect(() => {
    let active = true;
    const loadHistory = async () => {
      try {
        const data = await getMigrationHistory(effectiveSessionId);
        if (active) {
          setRecords(Array.isArray(data) ? data : []);
          setFetchError(null);
        }
      } catch (err) {
        if (active) {
          setFetchError(err.message || "Unable to fetch migration audit log");
        }
      }
    };
    void loadHistory();

    return () => {
      active = false;
    };
  }, [effectiveSessionId, refreshTrigger]);

  const handleManualRefresh = async () => {
    setIsRefreshing(true);
    try {
      const data = await getMigrationHistory(effectiveSessionId);
      setRecords(Array.isArray(data) ? data : []);
      setFetchError(null);
    } catch (err) {
      setFetchError(err.message || "Unable to fetch migration audit log");
    } finally {
      setIsRefreshing(false);
    }
  };

  const counts = useMemo(() => {
    let applied = 0;
    let failed = 0;
    for (const item of records) {
      if (item.status === "APPLIED") applied += 1;
      else if (item.status === "FAILED") failed += 1;
    }
    return { applied, failed };
  }, [records]);

  return (
    <div className="card history-card">
      <div className="history-header">
        <div style={{ display: "flex", alignItems: "center", gap: "10px", flexWrap: "wrap" }}>
          <h3 className="card-title">📜 Migration Audit Log (`migration_record`)</h3>
          <span className="badge badge-editor">{records.length} Runs</span>
          {counts.applied > 0 && (
            <span className="exec-result-badge exec-result-badge-success">
              ✓ {counts.applied} Applied
            </span>
          )}
          {counts.failed > 0 && (
            <span className="exec-result-badge exec-result-badge-failed">
              ✗ {counts.failed} Failed
            </span>
          )}
        </div>

        <div className="history-controls">
          <div className="history-filter-group">
            <button
              type="button"
              className={`history-filter-btn ${scope === "ALL" ? "history-filter-active" : ""}`}
              onClick={() => setScope("ALL")}
            >
              All Sessions
            </button>
            <button
              type="button"
              className={`history-filter-btn ${scope === "SESSION" ? "history-filter-active" : ""}`}
              onClick={() => setScope("SESSION")}
              disabled={!sessionId}
              title={sessionId ? `Filter to Session #${sessionId}` : "Launch sandbox to filter by session"}
            >
              {sessionId ? `Session #${sessionId}` : "Active Session"}
            </button>
          </div>

          <button
            type="button"
            className="btn btn-secondary"
            style={{ padding: "4px 10px", fontSize: "12px" }}
            onClick={handleManualRefresh}
            disabled={isRefreshing}
            title="Fetch latest migration_record audit entries from backend"
          >
            {isRefreshing && <span className="btn-spinner" aria-hidden="true" />}
            <span>{isRefreshing ? "Refreshing..." : "↻ Refresh"}</span>
          </button>
        </div>
      </div>

      {fetchError && (
        <div className="history-error-banner">
          ⚠️ Could not load migration history from backend: {fetchError}
        </div>
      )}

      <div className="table-responsive">
        <table className="history-table">
          <thead>
            <tr>
              <th style={{ width: "75px" }}>Run ID</th>
              <th style={{ width: "90px" }}>Session</th>
              <th style={{ width: "120px" }}>Timestamp</th>
              <th>Executed SQL Statement</th>
              <th style={{ width: "105px" }}>Latency</th>
              <th style={{ width: "110px" }}>Outcome</th>
              {onSelectSql && <th style={{ width: "80px" }}>Action</th>}
            </tr>
          </thead>
          <tbody>
            {records.length === 0 ? (
              <tr>
                <td colSpan={onSelectSql ? "7" : "6"} className="empty-table-cell">
                  No migration audit entries recorded yet. Execute a DDL script above to log a run.
                </td>
              </tr>
            ) : (
              records.map((item) => {
                const timestamp =
                  item.timestamp ||
                  (item.appliedAt ? new Date(item.appliedAt).toLocaleTimeString() : "—");
                const sqlText = item.sql || item.rawSql || "";
                const shortChecksum = item.checksum ? item.checksum.substring(0, 8) : null;

                return (
                  <tr key={item.id}>
                    <td className="cell-id">#{item.id}</td>
                    <td className="cell-id">S-{item.sessionId ?? "—"}</td>
                    <td className="cell-time">{timestamp}</td>
                    <td className="cell-sql">
                      <code>{sqlText}</code>
                      {(shortChecksum || item.statementsExecuted || item.targetPort) && (
                        <div className="history-meta-sub">
                          {typeof item.statementsExecuted === "number" && (
                            <span>{item.statementsExecuted} stmt(s)</span>
                          )}
                          {item.targetPort && <span>port {item.targetPort}</span>}
                          {shortChecksum && <span>sha256:{shortChecksum}</span>}
                        </div>
                      )}
                      {item.status === "FAILED" && item.errorMessage && (
                        <div className="history-error-note">{item.errorMessage}</div>
                      )}
                    </td>
                    <td className="cell-latency">
                      {typeof item.executionTimeMs === "number" ? `${item.executionTimeMs} ms` : "—"}
                    </td>
                    <td>
                      <span
                        className={`status-pill ${
                          item.status === "APPLIED" ? "status-online" : "status-offline"
                        }`}
                        style={{ padding: "3px 10px", fontSize: "11px" }}
                      >
                        {item.status}
                      </span>
                    </td>
                    {onSelectSql && (
                      <td>
                        <button
                          type="button"
                          className="history-load-btn"
                          onClick={() => onSelectSql(sqlText)}
                          title="Load SQL into Migration Editor"
                        >
                          Load
                        </button>
                      </td>
                    )}
                  </tr>
                );
              })
            )}
          </tbody>
        </table>
      </div>
    </div>
  );
}
