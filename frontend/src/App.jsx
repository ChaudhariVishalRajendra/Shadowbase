import { useState, useEffect, useCallback, useMemo } from "react";
import MetricsCards from "./components/MetricsCards";
import MigrationEditor from "./components/MigrationEditor";
import MigrationHistoryTable from "./components/MigrationHistoryTable";
import ErrorTerminal from "./components/ErrorTerminal";
import { getLogSeverity, getLogText } from "./utils/logUtils";
import {
  checkBackendHealth,
  startSandbox,
  stopSandbox,
  getSandboxStatus,
  getLatestMetrics,
  registerCdcConnector,
  getCdcConnectorStatus,
  applyMigration,
  getMigrationHistory,
  seedMockTraffic,
  simulateTraffic,
  fetchSampleCdcEvents,
  fetchReplayErrors,
  subscribeToReplayStream,
} from "./services/api";
import "./index.css";

function App() {
  const [backendStatus, setBackendStatus] = useState("CHECKING");
  const [sandboxStatus, setSandboxStatus] = useState("IDLE");
  const [containerDetails, setContainerDetails] = useState({
    sessionId: null,
    sessionName: "Sandbox-Session",
    containerId: null,
    mappedPort: null,
    message: "Container is currently idle. Click 'Launch Sandbox' to start.",
  });

  const [isLoading, setIsLoading] = useState(false);

  const [cdcStatus, setCdcStatus] = useState("CONFIGURED");
  const [cdcDetails] = useState({
    mockDbPort: "3307",
    kafkaPort: "9092",
    zookeeperPort: "2181",
    debeziumPort: "8083",
    cdcTopic: "mockserver.sample_shop.customers",
  });

  const [metrics, setMetrics] = useState({
    sessionId: null,
    totalQueriesReplayed: 0,
    totalErrors: 0,
    errorRatePercentage: 0.0,
    status: "IDLE",
  });

  const [sqlScript, setSqlScript] = useState(
    "-- Safe Additive Migration\nALTER TABLE customers ADD COLUMN phone_number VARCHAR(20) NULL;"
  );
  const [isExecutingMigration, setIsExecutingMigration] = useState(false);
  const [migrationResult, setMigrationResult] = useState(null);
  const [migrationHistory, setMigrationHistory] = useState([]);

  const [throughput, setThroughput] = useState(0);
  const [isSimulatingTraffic, setIsSimulatingTraffic] = useState(false);
  const [isStreamingCdc, setIsStreamingCdc] = useState(false);
  const [autoScroll, setAutoScroll] = useState(true);
  const [severityFilter, setSeverityFilter] = useState("ALL");

  const [logs, setLogs] = useState([
    `[${new Date().toLocaleTimeString()}] System dashboard initialized. Ready for operations.`,
  ]);

  const nonReplayErrorCount = useMemo(
    () =>
      logs.filter(
        (entry) => getLogSeverity(getLogText(entry)) === "ERRORS" && entry?.type !== "SQL_EXCEPTION"
      ).length,
    [logs]
  );
  const sqlExceptionLogCount = useMemo(
    () => logs.filter((entry) => entry?.type === "SQL_EXCEPTION").length,
    [logs]
  );
  const totalErrorAlerts =
    Math.max(metrics.totalErrors || 0, sqlExceptionLogCount) + nonReplayErrorCount;

  const handleErrorBadgeClick = () => {
    setSeverityFilter("ERRORS");
    const el = document.getElementById("error-terminal");
    if (el) {
      el.scrollIntoView({ behavior: "smooth" });
    }
  };

  const addLog = useCallback((entry) => {
    if (typeof entry === "string") {
      setLogs((prev) => [...prev, `[${new Date().toLocaleTimeString()}] ${entry}`]);
    } else if (entry && typeof entry === "object") {
      setLogs((prev) => {
        if (entry.errorId && prev.some((item) => item?.errorId === entry.errorId)) {
          return prev;
        }
        return [
          ...prev,
          {
            ...entry,
            timestamp: entry.timestamp || new Date().toLocaleTimeString(),
          },
        ];
      });
    }
  }, []);

  const mapReplayErrorToCard = useCallback((err) => {
    const code = err.sqlErrorCode || "EXCEPTION";
    const title = err.errorTitle || (String(code) === "1054" ? "Unknown Column" : "SQL Exception");
    const table = err.table || err.targetTable || "unknown";
    const sqlText = err.sql || err.originalPayload || "";
    const exceptionText = err.sqlExceptionText || err.message || "Replay execution failed";
    const ts = err.occurredAt
      ? new Date(err.occurredAt).toLocaleTimeString()
      : new Date().toLocaleTimeString();

    return {
      type: "SQL_EXCEPTION",
      errorId: err.errorId || err.id || null,
      sessionId: err.sessionId || null,
      text: `ERROR: [Error ${code}: ${title}] on '${table}' — ${exceptionText} | SQL: ${sqlText}`,
      sqlErrorCode: code,
      errorTitle: title,
      sqlState: err.sqlState || "",
      table,
      failedOperation: err.failedOperation || "DML",
      missingColumn: err.missingColumn || null,
      sql: sqlText,
      sqlExceptionText: exceptionText,
      timestamp: ts,
    };
  }, []);

  const loadPersistedReplayErrors = useCallback(
    async (sessionId = null) => {
      try {
        const persisted = await fetchReplayErrors(sessionId);
        if (Array.isArray(persisted) && persisted.length > 0) {
          persisted
            .slice()
            .reverse()
            .forEach((item) => addLog(mapReplayErrorToCard(item)));
        }
      } catch {
        // Replay errors endpoint unavailable when backend is offline
      }
    },
    [addLog, mapReplayErrorToCard]
  );

  const refreshMetrics = useCallback(async () => {
    try {
      const data = await getLatestMetrics();
      if (data) {
        setMetrics(data);
      }
    } catch {
      // Backend offline or idle
    }
  }, []);

  const refreshMigrationHistory = useCallback(async (sessionId) => {
    if (!sessionId) return;
    try {
      const records = await getMigrationHistory(sessionId);
      if (Array.isArray(records)) {
        setMigrationHistory(records);
      }
    } catch {
      // History endpoint unavailable
    }
  }, []);

  const checkHealth = useCallback(async () => {
    try {
      const data = await checkBackendHealth();
      setBackendStatus("ONLINE");
      addLog(`Backend responded: ${data.service} is UP (${data.message}).`);
    } catch {
      setBackendStatus("OFFLINE");
      addLog("ERROR: Backend connection failed. Make sure Spring Boot is running on port 8080.");
    }
  }, [addLog]);

  const checkCdcCluster = useCallback(async () => {
    setCdcStatus("CHECKING");
    addLog("Probing Debezium Connect cluster status via backend...");
    try {
      const data = await getCdcConnectorStatus();
      if (data && data.connected) {
        setCdcStatus("ONLINE");
        const connectorState = data.status?.connector?.state || "RUNNING";
        addLog(`SUCCESS: Debezium Connect is running! Connector State: ${connectorState}`);
      } else {
        setCdcStatus("READY");
        addLog("Debezium Connect cluster not connected yet. Start Docker Compose or register connector.");
      }
    } catch (err) {
      setCdcStatus("OFFLINE");
      addLog(`ERROR: CDC cluster probe failed (${err.message}). Ensure docker-compose is running.`);
    }
  }, [addLog]);

  useEffect(() => {
    let active = true;
    const initDashboard = async () => {
      await checkHealth();
      await refreshMetrics();
      await checkCdcCluster();
      try {
        const data = await getSandboxStatus();
        if (active && data && data.status === "RUNNING") {
          setSandboxStatus("RUNNING");
          setContainerDetails({
            sessionId: data.sessionId,
            sessionName: data.sessionName,
            containerId: data.containerId,
            mappedPort: data.mappedPort,
            message: data.message,
          });
          addLog(`Found existing container already running on port ${data.mappedPort}`);
          await refreshMetrics();
          await refreshMigrationHistory(data.sessionId);
          await loadPersistedReplayErrors(data.sessionId);
        }
      } catch {
        // Ignore initial status probe failure when backend is down
      }
    };
    void initDashboard();
    return () => {
      active = false;
    };
  }, [checkHealth, refreshMetrics, checkCdcCluster, refreshMigrationHistory, loadPersistedReplayErrors, addLog]);

  useEffect(() => {
    if (!isStreamingCdc) return undefined;

    let active = true;
    const unsubscribe = subscribeToReplayStream({
      onConnected: (info) => {
        if (active) {
          addLog(`SUCCESS: [SSE] ${info.message || "Connected to real-time replay stream."}`);
        }
      },
      onCdcSql: (payload) => {
        if (!active) return;
        const sqlText = payload.generatedSql ? ` | SQL: ${payload.generatedSql}` : "";
        const replayTag = payload.replayStatus ? ` [${payload.replayStatus}]` : "";
        addLog(`[CDC-SQL #${payload.sequence}]${replayTag} Table: ${payload.table} | OP: ${payload.op}${sqlText}`);
        setThroughput(18);
      },
      onReplayError: (errPayload) => {
        if (!active) return;
        addLog(mapReplayErrorToCard(errPayload));
        refreshMetrics();
      },
      onMetricsUpdate: (updatedMetrics) => {
        if (active && updatedMetrics) {
          setMetrics(updatedMetrics);
        }
      },
    });

    const loadRecent = async () => {
      try {
        const events = await fetchSampleCdcEvents();
        if (active && events && events.length > 0) {
          events.slice(0, 2).forEach((ev) => {
            const sqlPart = ev.generatedSql ? ` | SQL: ${ev.generatedSql}` : ` | AFTER: ${JSON.stringify(ev.after)}`;
            addLog(`[CDC-EVENT] Topic: ${ev.topic} | OP: ${ev.op} | TABLE: ${ev.table}${sqlPart}`);
          });
        }
      } catch {
        // Silent fallback if backend offline
      }
    };
    void loadRecent();

    return () => {
      active = false;
      unsubscribe();
      setThroughput(0);
    };
  }, [isStreamingCdc, addLog, refreshMetrics, mapReplayErrorToCard]);

  const handleExecuteMigration = async () => {
    if (sandboxStatus !== "RUNNING") {
      addLog("WARNING: Cannot apply migration. Please launch the sandbox container first.");
      return;
    }

    const activeSessionId = containerDetails.sessionId || 1;
    setIsExecutingMigration(true);
    addLog(`Executing DDL migration on sandbox (Session #${activeSessionId})...`);

    try {
      const res = await applyMigration(activeSessionId, sqlScript);
      setMigrationResult(res);

      if (res.status === "APPLIED") {
        addLog(`SUCCESS: DDL applied in ${res.executionTimeMs} ms! (Migration ID: ${res.migrationId})`);
        if (res.warnings && res.warnings.length > 0) {
          res.warnings.forEach((w) => addLog(`WARNING: ${w}`));
        }
      } else {
        addLog(`FAILED: Migration error: ${res.errorMessage}`);
      }

      refreshMetrics();
      refreshMigrationHistory(activeSessionId);
    } catch (err) {
      setMigrationResult({
        status: "FAILED",
        errorMessage: err.message,
      });
      addLog(`ERROR executing migration: ${err.message}`);
    } finally {
      setIsExecutingMigration(false);
    }
  };

  const handleRegisterConnector = async () => {
    addLog("Sending registration request for Debezium MySQL connector...");
    try {
      const res = await registerCdcConnector();
      if (res.success) {
        addLog("SUCCESS: Debezium connector 'mock-mysql-connector' registered with cluster!");
        setCdcStatus("ONLINE");
      } else {
        addLog(`ERROR: ${res.message}`);
      }
    } catch (err) {
      addLog(`ERROR: Failed to register connector (${err.message})`);
    }
  };

  const handleToggleCdcStream = () => {
    setIsStreamingCdc((prev) => !prev);
    addLog(`CDC Live Event Stream toggled: ${!isStreamingCdc ? "ACTIVE (Polling Kafka Topics)" : "PAUSED"}`);
  };

  const handleSeedTraffic = async () => {
    addLog("Seeding Mock Production MySQL (Port 3307) with realistic customer transactions...");
    try {
      const res = await seedMockTraffic();
      if (res.success) {
        addLog(`SUCCESS: ${res.message}`);
        setThroughput(25);
        setTimeout(() => setThroughput(0), 4000);
      } else {
        addLog(`ERROR: ${res.message}`);
      }
      refreshMetrics();
    } catch (err) {
      addLog(`ERROR: Failed to seed mock data (${err.message})`);
    }
  };

  const handleSimulateTraffic = async () => {
    setIsSimulatingTraffic(true);
    setThroughput(48);
    addLog("Simulating 10 customer & order transactions into Mock MySQL...");

    try {
      const res = await simulateTraffic(10);
      if (res.success) {
        addLog(`SUCCESS: ${res.message}`);
        addLog("CDC: Debezium captured row events from binlog and published to Kafka!");
      } else {
        addLog(`ERROR: ${res.message}`);
      }
      refreshMetrics();
    } catch (err) {
      addLog(`ERROR: Simulated traffic failed (${err.message})`);
    } finally {
      setIsSimulatingTraffic(false);
      setTimeout(() => setThroughput(0), 5000);
    }
  };

  const handleStartContainer = async () => {
    setIsLoading(true);
    setSandboxStatus("STARTING");
    addLog("Requesting backend to spin up MySQL 8.0 container on Docker Desktop...");

    try {
      const data = await startSandbox("Production-Clone-Session");
      setSandboxStatus("RUNNING");
      setContainerDetails({
        sessionId: data.sessionId,
        sessionName: data.sessionName,
        containerId: data.containerId,
        mappedPort: data.mappedPort,
        message: data.message,
      });

      const shortId = data.containerId ? data.containerId.substring(0, 12) : "started";
      addLog(`SUCCESS: Container launched! ID: ${shortId}, Mapped Port: ${data.mappedPort}`);
      addLog("SCHEMA: Baseline tables ('customers', 'orders') seeded into 'sample_shop'.");
      refreshMetrics();
      refreshMigrationHistory(data.sessionId);
    } catch (err) {
      setSandboxStatus("FAILED");
      setContainerDetails((prev) => ({
        ...prev,
        containerId: null,
        mappedPort: null,
        message: err.message || "Failed to launch MySQL sandbox container.",
      }));
      addLog(`ERROR: Failed to start container (${err.message}). Is Docker Desktop running?`);
    } finally {
      setIsLoading(false);
    }
  };

  const handleStopContainer = async () => {
    setIsLoading(true);
    setSandboxStatus("STOPPING");
    addLog("Requesting backend to stop and terminate container...");

    try {
      const data = await stopSandbox();
      setSandboxStatus("STOPPED");
      setContainerDetails({
        sessionId: null,
        sessionName: "None",
        containerId: null,
        mappedPort: null,
        message: data.message,
      });

      addLog("SUCCESS: Container terminated and memory cleaned up.");
      refreshMetrics();
    } catch (err) {
      addLog(`ERROR: Failed to stop container (${err.message})`);
    } finally {
      setIsLoading(false);
    }
  };

  return (
    <div className="container">
      <header className="navbar">
        <div className="logo-group">
          <span className="logo">🛡️</span>
          <div>
            <h1 className="title">ShadowBase</h1>
            <p className="subtitle">Zero-Downtime Schema Migration Sandbox</p>
          </div>
        </div>

        <div className="status-badge-group" style={{ alignItems: "center", flexWrap: "wrap" }}>
          <button
            type="button"
            onClick={handleErrorBadgeClick}
            className={`error-badge-btn ${totalErrorAlerts > 0 ? "error-badge-alert" : ""}`}
            title="Filter terminal to view SQL & system errors"
          >
            <span>{totalErrorAlerts > 0 ? "🚨" : "🔔"}</span>
            <span>Errors</span>
            <span className="error-count-chip">{totalErrorAlerts}</span>
          </button>
          <a
            href="http://localhost:8080/swagger-ui/index.html"
            target="_blank"
            rel="noopener noreferrer"
            title="Open OpenAPI 3.0 Swagger UI in new tab"
            className="pill pill-blue"
            style={{ textDecoration: "none", display: "inline-flex", alignItems: "center", gap: "6px" }}
          >
            ⚡ Swagger API Docs
          </a>
          <span className={`pill ${backendStatus === "ONLINE" ? "pill-green" : "pill-red"}`}>
            Backend: {backendStatus}
          </span>
          <span className={`pill ${sandboxStatus === "RUNNING" ? "pill-green" : "pill-gray"}`}>
            Sandbox: {sandboxStatus}
          </span>
          <span className={`pill ${cdcStatus === "ONLINE" ? "pill-blue" : "pill-gray"}`}>
            CDC Pipeline: {cdcStatus}
          </span>
        </div>
      </header>

      <main className="content">
        <MetricsCards
          metrics={metrics}
          targetDatabase="sample_shop"
          isLiveStreaming={isStreamingCdc}
        />

        <div className="card">
          <div className="card-header">
            <h2 className="card-title">📦 Ephemeral MySQL Sandbox (Testcontainers)</h2>
          </div>

          <p className="card-desc">
            Spins up an isolated MySQL 8.0 Docker container on demand, 
            binds it to a dynamic free port, and seeds the <code>sample_shop</code> baseline schema.
          </p>

          <div className="info-grid">
            <div className="info-box">
              <span className="info-label">SANDBOX STATUS</span>
              <span className={`info-val ${sandboxStatus === "RUNNING" ? "text-green" : "text-gray"}`}>
                {sandboxStatus}
              </span>
            </div>

            <div className="info-box">
              <span className="info-label">DYNAMIC PORT</span>
              <span className="info-val font-mono">
                {containerDetails.mappedPort ? containerDetails.mappedPort : "Not Bound"}
              </span>
            </div>

            <div className="info-box">
              <span className="info-label">TARGET DATABASE</span>
              <span className="info-val font-mono">sample_shop</span>
            </div>

            <div className="info-box">
              <span className="info-label">CONTAINER ID</span>
              <span className="info-val font-mono" style={{ fontSize: "12px" }}>
                {containerDetails.containerId ? containerDetails.containerId.substring(0, 16) + "..." : "None"}
              </span>
            </div>
          </div>

          <div className="actions">
            {sandboxStatus !== "RUNNING" ? (
              <button
                className="btn btn-primary"
                onClick={handleStartContainer}
                disabled={isLoading || backendStatus !== "ONLINE"}
              >
                {sandboxStatus === "STARTING" ? "Spinning Up Docker..." : "🚀 Launch Sandbox Container"}
              </button>
            ) : (
              <button
                className="btn btn-danger"
                onClick={handleStopContainer}
                disabled={isLoading}
              >
                {sandboxStatus === "STOPPING" ? "Stopping..." : "🛑 Terminate Sandbox Container"}
              </button>
            )}

            <button className="btn btn-secondary" onClick={checkHealth} disabled={isLoading}>
              🔄 Ping Backend
            </button>
          </div>

          {containerDetails.message && (
            <div className="status-note">
              <strong>Status:</strong> {containerDetails.message}
            </div>
          )}
        </div>

        <div className="card">
          <div className="card-header">
            <h2 className="card-title">📡 Mock CDC Pipeline (Kafka & Debezium)</h2>
          </div>

          <p className="card-desc">
            Orchestrates Mock Production MySQL (Port 3307 with ROW binlog), Zookeeper (2181), 
            Apache Kafka (9092), and Debezium Connect (8083).
          </p>

          <div className="info-grid">
            <div className="info-box">
              <span className="info-label">MOCK PROD MYSQL</span>
              <span className="info-val font-mono">Port {cdcDetails.mockDbPort} (ROW Binlog)</span>
            </div>

            <div className="info-box">
              <span className="info-label">KAFKA BROKER</span>
              <span className="info-val font-mono">localhost:{cdcDetails.kafkaPort}</span>
            </div>

            <div className="info-box">
              <span className="info-label">DEBEZIUM CONNECT</span>
              <span className="info-val font-mono">localhost:{cdcDetails.debeziumPort}</span>
            </div>

            <div className="info-box">
              <span className="info-label">STREAMING CDC TOPIC</span>
              <span className="info-val font-mono" style={{ fontSize: "11px" }}>
                {cdcDetails.cdcTopic}
              </span>
            </div>
          </div>

          <div className="actions">
            <button
              className="btn btn-secondary"
              onClick={checkCdcCluster}
              disabled={isLoading}
            >
              🔍 Ping Debezium Connect (:8083)
            </button>

            <button
              className="btn btn-primary"
              onClick={handleRegisterConnector}
              disabled={isLoading}
            >
              🚀 Register Debezium Connector
            </button>
          </div>
        </div>

        <MigrationEditor
          sqlScript={sqlScript}
          setSqlScript={setSqlScript}
          sandboxStatus={sandboxStatus}
          mappedPort={containerDetails.mappedPort}
          sessionId={containerDetails.sessionId}
          onExecuteMigration={handleExecuteMigration}
          isExecuting={isExecutingMigration}
          executionResult={migrationResult}
        />

        <MigrationHistoryTable history={migrationHistory} />

        <ErrorTerminal
          logs={logs}
          onClearLogs={() => setLogs([])}
          autoScroll={autoScroll}
          setAutoScroll={setAutoScroll}
          throughput={throughput}
          onSeedTraffic={handleSeedTraffic}
          onSimulateTraffic={handleSimulateTraffic}
          isSimulating={isSimulatingTraffic}
          isStreamingCdc={isStreamingCdc}
          onToggleCdcStream={handleToggleCdcStream}
          severityFilter={severityFilter}
          onSeverityFilterChange={setSeverityFilter}
        />
      </main>

      <footer className="footer">
        ShadowBase • Zero-Downtime Schema Migration Sandbox • Clean Architecture
      </footer>
    </div>
  );
}

export default App;
