/**
 * api.js - Centralized API Client for ShadowBase
 * 
 * Why this file exists:
 * In professional software development, API endpoints should not be hardcoded
 * across multiple React components. Instead, all HTTP communication with the 
 * Spring Boot backend is organized cleanly in a single service layer.
 */

const API_BASE_URL = "http://localhost:8080/api/v1";

/**
 * Pings the backend health endpoint.
 * @returns {Promise<Object>} HealthResponse
 */
export async function checkBackendHealth() {
  const response = await fetch(`${API_BASE_URL}/health`);
  if (!response.ok) {
    throw new Error(`Health check failed with status: ${response.status}`);
  }
  return response.json();
}

/**
 * Starts an ephemeral MySQL container via Testcontainers.
 * @param {string} sessionName
 * @returns {Promise<Object>} SandboxResponse
 */
export async function startSandbox(sessionName = "Migration-Session-1") {
  const response = await fetch(`${API_BASE_URL}/sandbox/start`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ sessionName }),
  });
  const payload = await response.json().catch(() => null);
  if (!response.ok) {
    throw new Error(payload?.message || payload?.errorMessage || `Failed to start sandbox: HTTP ${response.status}`);
  }
  return payload;
}

/**
 * Stops and destroys the running sandbox container.
 * @returns {Promise<Object>} SandboxResponse
 */
export async function stopSandbox() {
  const response = await fetch(`${API_BASE_URL}/sandbox/stop`, {
    method: "POST",
  });
  if (!response.ok) {
    throw new Error(`Failed to stop sandbox: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Fetches the current live status and mapped port of the sandbox container.
 * @returns {Promise<Object>} SandboxResponse
 */
export async function getSandboxStatus() {
  const response = await fetch(`${API_BASE_URL}/sandbox/status`);
  if (!response.ok) {
    throw new Error(`Failed to get status: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Fetches live query replay and error metrics for a specific session.
 * @param {number|string} sessionId
 * @returns {Promise<Object>} MetricResponse
 */
export async function getSessionMetrics(sessionId) {
  const response = await fetch(`${API_BASE_URL}/metrics/${sessionId}`);
  if (!response.ok) {
    throw new Error(`Failed to fetch metrics for session ${sessionId}: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Fetches the latest session metrics.
 * @returns {Promise<Object>} MetricResponse
 */
export async function getLatestMetrics() {
  const response = await fetch(`${API_BASE_URL}/metrics/latest`);
  if (!response.ok) {
    throw new Error(`Failed to fetch latest metrics: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Registers the Debezium MySQL connector via Spring Boot backend.
 * @returns {Promise<Object>} Registration response
 */
export async function registerCdcConnector() {
  const response = await fetch(`${API_BASE_URL}/cdc/connector/register`, {
    method: "POST",
  });
  if (!response.ok) {
    throw new Error(`Failed to register connector: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Checks the status of the registered Debezium connector.
 * @returns {Promise<Object>} Connector status
 */
export async function getCdcConnectorStatus() {
  const response = await fetch(`${API_BASE_URL}/cdc/connector/status`);
  if (!response.ok) {
    throw new Error(`Failed to get connector status: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Applies a SQL DDL migration statement onto the running shadow container.
 * @param {number|string} sessionId
 * @param {string} sql
 * @returns {Promise<Object>} MigrationApplyResponse
 */
export async function applyMigration(sessionId, sql) {
  const response = await fetch(`${API_BASE_URL}/migrations/apply`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ sessionId, sql }),
  });
  const payload = await response.json().catch(() => null);
  if (!response.ok) {
    throw new Error(payload?.errorMessage || payload?.message || `Migration failed: HTTP ${response.status}`);
  }
  return payload;
}

/**
 * Sends SQL migration script to backend JSqlParser AST analyzer endpoint.
 * @param {string} sql
 * @param {number|string|null} sessionId
 * @returns {Promise<Object>} SqlAnalysisResponse
 */
export async function analyzeMigrationSql(sql, sessionId = null) {
  const response = await fetch(`${API_BASE_URL}/migrations/analyze`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ sessionId, sql }),
  });
  if (!response.ok) {
    throw new Error(`AST analysis failed: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Fetches migration execution audit history for a specific session, or all sessions when omitted.
 * @param {number|string|null} sessionId
 * @returns {Promise<Array>} List of MigrationRecords
 */
export async function getMigrationHistory(sessionId = null) {
  const url =
    sessionId !== null && sessionId !== undefined && sessionId !== ""
      ? `${API_BASE_URL}/migrations/history/${sessionId}`
      : `${API_BASE_URL}/migrations/history`;
  const response = await fetch(url);
  if (!response.ok) {
    throw new Error(`Failed to fetch history: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Validates and exports the SQL migration script from the backend as a clean .sql file.
 * @param {string} sql
 * @param {number|string|null} sessionId
 * @returns {Promise<{blob: Blob, filename: string, riskLevel: string|null, checksum: string|null}>}
 */
export async function exportValidatedMigrationSql(sql, sessionId = null) {
  const response = await fetch(`${API_BASE_URL}/migrations/export`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ sessionId, sql }),
  });

  if (!response.ok) {
    const payload = await response.json().catch(() => null);
    const err = new Error(
      payload?.errorMessage || payload?.message || `Export validation failed: HTTP ${response.status}`
    );
    err.statusCode = response.status;
    throw err;
  }

  const disposition = response.headers.get("Content-Disposition") || "";
  const utf8Match = disposition.match(/filename\*=(?:UTF-8'')?([^;\n]+)/i);
  const plainMatch = disposition.match(/filename="?([^";]+)"?/i);
  let filename = `shadowbase_validated_migration_${Date.now()}.sql`;
  if (utf8Match?.[1]) {
    filename = decodeURIComponent(utf8Match[1].trim().replace(/^"|"$/g, ""));
  } else if (plainMatch?.[1] && !plainMatch[1].startsWith("=?")) {
    filename = plainMatch[1].trim();
  }
  const riskLevel = response.headers.get("X-ShadowBase-Risk-Level");
  const checksum = response.headers.get("X-ShadowBase-Checksum");
  const blob = await response.blob();

  return { blob, filename, riskLevel, checksum };
}

/**
 * Seeds initial bulk transactions into Mock Production MySQL.
 * @returns {Promise<Object>}
 */
export async function seedMockTraffic() {
  const response = await fetch(`${API_BASE_URL}/traffic/seed`, {
    method: "POST",
  });
  if (!response.ok) {
    throw new Error(`Failed to seed mock traffic: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Generates on-demand simulated customer transactions.
 * @param {number} count
 * @returns {Promise<Object>}
 */
export async function simulateTraffic(count = 10) {
  const response = await fetch(`${API_BASE_URL}/traffic/simulate?count=${count}`, {
    method: "POST",
  });
  if (!response.ok) {
    throw new Error(`Failed to simulate traffic: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Fetches Mock MySQL row counts.
 * @returns {Promise<Object>}
 */
export async function getMockTrafficStatus() {
  const response = await fetch(`${API_BASE_URL}/traffic/status`);
  if (!response.ok) {
    throw new Error(`Failed to get traffic status: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Fetches sample Debezium CDC change events for live console streaming.
 * @returns {Promise<Array>}
 */
export async function fetchSampleCdcEvents() {
  const response = await fetch(`${API_BASE_URL}/cdc/events/sample`);
  if (!response.ok) {
    throw new Error(`Failed to fetch CDC events: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Fetches Kafka CDC consumer telemetry (consumed event counts).
 * @returns {Promise<Object>}
 */
export async function getCdcConsumerStats() {
  const response = await fetch(`${API_BASE_URL}/cdc/consumer/stats`);
  if (!response.ok) {
    throw new Error(`Failed to fetch consumer stats: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Fetches generated SQL replay previews for recent CDC events.
 * @returns {Promise<Array>}
 */
export async function fetchReplaySqlPreviews() {
  const response = await fetch(`${API_BASE_URL}/replay/preview`);
  if (!response.ok) {
    throw new Error(`Failed to fetch replay previews: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Fetches persisted SQL replay errors from the system database.
 * @param {number|string|null} sessionId
 * @returns {Promise<Array>}
 */
export async function fetchReplayErrors(sessionId = null) {
  const url = sessionId
    ? `${API_BASE_URL}/replay/errors/${sessionId}`
    : `${API_BASE_URL}/replay/errors`;
  const response = await fetch(url);
  if (!response.ok) {
    throw new Error(`Failed to fetch replay errors: HTTP ${response.status}`);
  }
  return response.json();
}

/**
 * Subscribes to real-time replay logs and SQL errors via Server-Sent Events (SSE).
 * Returns a cleanup function that closes the EventSource connection.
 */
export function subscribeToReplayStream({ onConnected, onCdcSql, onReplayError, onMetricsUpdate, onError } = {}) {
  const eventSource = new EventSource(`${API_BASE_URL}/replay/stream`);

  const safeParse = (raw) => {
    try {
      return JSON.parse(raw);
    } catch {
      return { raw };
    }
  };

  eventSource.addEventListener("connected", (event) => {
    if (onConnected) onConnected(safeParse(event.data));
  });

  eventSource.addEventListener("cdc-sql", (event) => {
    if (onCdcSql) onCdcSql(safeParse(event.data));
  });

  eventSource.addEventListener("replay-error", (event) => {
    if (onReplayError) onReplayError(safeParse(event.data));
  });

  eventSource.addEventListener("replay-metrics", (event) => {
    if (onMetricsUpdate) onMetricsUpdate(safeParse(event.data));
  });

  eventSource.onerror = (err) => {
    if (onError) onError(err);
  };

  return () => {
    eventSource.close();
  };
}






