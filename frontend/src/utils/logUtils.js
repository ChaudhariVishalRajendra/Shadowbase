export function getLogText(logItem) {
  return typeof logItem === "string" ? logItem : logItem?.text || "";
}

export function getLogSeverity(text) {
  const upper = text.toUpperCase();
  if (
    upper.includes("ERROR") ||
    upper.includes("FAILED") ||
    upper.includes("EXCEPTION") ||
    upper.includes("WARNING") ||
    upper.includes("CRITICAL")
  ) {
    return "ERRORS";
  }
  if (upper.includes("SUCCESS") || upper.includes("APPLIED")) {
    return "SUCCESS";
  }
  return "INFO";
}
