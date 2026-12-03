/**
 * Top Navbar Component (Streamlined for Sidebar Layout)
 * 
 * Displays:
 * 1. Breadcrumb navigation with active tab name
 * 2. Active environment status indicator
 * 3. Quick session info
 */
export default function Navbar({
  sandboxStatus,
  mappedPort,
  sessionName,
  activeTab = "dashboard",
  errorCount = 0,
  onErrorBadgeClick,
}) {
  const tabTitles = {
    dashboard: "Overview Dashboard",
    editor: "Migration SQL Editor",
    terminal: "Live Error Console",
    history: "Audit History",
  };

  return (
    <header className="navbar">
      {/* Breadcrumb Info */}
      <div className="breadcrumb-area">
        <span className="breadcrumb-root">ShadowBase</span>
        <span className="breadcrumb-separator">/</span>
        <span className="breadcrumb-current">
          {tabTitles[activeTab] || "Overview Dashboard"}
        </span>
        <span className="badge badge-editor" style={{ marginLeft: "10px" }}>
          Session: {sessionName || "Active"}
        </span>
      </div>

      {/* Right-Side Status Info & Docs */}
      <div className="navbar-actions" style={{ display: "flex", alignItems: "center", gap: "10px" }}>
        <a
          href="http://localhost:8080/swagger-ui/index.html"
          target="_blank"
          rel="noopener noreferrer"
          title="Open OpenAPI 3.0 Swagger UI in new tab"
          style={{
            display: "inline-flex",
            alignItems: "center",
            gap: "6px",
            padding: "4px 10px",
            fontSize: "12px",
            textDecoration: "none",
            borderRadius: "6px",
            border: "1px solid rgba(88, 166, 255, 0.4)",
            color: "#58a6ff",
            background: "rgba(56, 139, 253, 0.1)",
            fontWeight: "500",
            transition: "all 0.2s"
          }}
        >
          <span>⚡</span> Swagger API Docs
        </a>

        <button
          type="button"
          onClick={onErrorBadgeClick}
          className={`error-badge-btn ${errorCount > 0 ? "error-badge-alert" : ""}`}
          title="View SQL & system error alerts"
        >
          <span>{errorCount > 0 ? "🚨" : "🔔"}</span>
          <span>Errors</span>
          <span className="error-count-chip">{errorCount}</span>
        </button>

        {sandboxStatus === "RUNNING" ? (
          <span className="status-pill status-online">
            <span className="status-dot"></span>
            Container: Active on Port {mappedPort}
          </span>
        ) : sandboxStatus === "STARTING" ? (
          <span className="status-pill status-idle">
            <span className="status-dot"></span>
            Initializing Testcontainers...
          </span>
        ) : (
          <span className="status-pill status-idle">
            <span className="status-dot"></span>
            Container: Idle
          </span>
        )}
      </div>
    </header>
  );
}
