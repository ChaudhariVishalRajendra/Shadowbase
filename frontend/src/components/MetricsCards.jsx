export default function MetricsCards({
  metrics = {
    sessionId: null,
    totalQueriesReplayed: 0,
    totalErrors: 0,
    errorRatePercentage: 0.0,
    status: "IDLE",
  },
  targetDatabase = "sample_shop",
  isLiveStreaming = false,
}) {
  const totalErrors = metrics.totalErrors || 0;
  const totalReplayed = metrics.totalQueriesReplayed || 0;
  const errorRate = Number(metrics.errorRatePercentage || 0);
  const isErrorFree = totalErrors === 0;
  const isActive = metrics.status === "RUNNING" || metrics.status === "ACTIVE";
  const clampedPercent = Math.min(Math.max(errorRate, 0), 100);

  return (
    <section className="metrics-grid">
      <div className="metric-card" title="Total CDC DML statements replayed onto the shadow MySQL container">
        <div className="metric-title-row">
          <span className="metric-title">Captured Traffic Volume</span>
          {isLiveStreaming && <span className="metric-live-tag">LIVE</span>}
        </div>
        <div className="metric-value" style={{ color: "#58a6ff" }}>
          {totalReplayed.toLocaleString()}
          <span style={{ fontSize: "14px", fontWeight: "normal", color: "#8b949e", marginLeft: "6px" }}>
            queries
          </span>
        </div>
        <div className="metric-subtext">
          {isActive || isLiveStreaming ? "Replaying live from Mock MySQL binlog" : "Awaiting traffic replay engine"}
        </div>
      </div>

      <div
        className={`metric-card ${!isErrorFree ? "metric-card-alert" : ""}`}
        title="Percentage of replayed CDC transactions that threw SQL exceptions on the shadow schema"
      >
        <div className="metric-title-row">
          <span className="metric-title">Replay Error Rate</span>
          {!isErrorFree && <span className="metric-alert-tag">BREAKING</span>}
        </div>
        <div
          className="metric-value"
          style={{ color: isErrorFree ? "#3fb950" : "#f85149" }}
        >
          {errorRate.toFixed(2)}%
        </div>
        <div className="error-rate-track" title={`Error rate: ${errorRate.toFixed(2)}%`}>
          <div
            className="error-rate-fill"
            style={{
              width: `${isErrorFree ? 100 : Math.max(clampedPercent, 6)}%`,
              backgroundColor: isErrorFree ? "#238636" : "#f85149",
            }}
          />
        </div>
        <div className="metric-subtext">
          {totalErrors} breaking SQL exceptions captured
        </div>
      </div>

      <div className="metric-card" title="Isolated schema name inside the ephemeral MySQL 8.0 sandbox">
        <div className="metric-title">Target Database</div>
        <div className="metric-value" style={{ fontSize: "20px" }}>
          {targetDatabase}
        </div>
        <div className="metric-subtext">
          MySQL 8.0 • Isolated Sandbox Clone
        </div>
      </div>

      <div className="metric-card" title="Current SandboxSession status and session identifier">
        <div className="metric-title">Session State</div>
        <div
          className="metric-value"
          style={{
            fontSize: "20px",
            color: isActive ? "#3fb950" : "#8b949e",
          }}
        >
          {metrics.status || "IDLE"}
        </div>
        <div className="metric-subtext">
          Session #{metrics.sessionId ? metrics.sessionId : "None"}
        </div>
      </div>
    </section>
  );
}
