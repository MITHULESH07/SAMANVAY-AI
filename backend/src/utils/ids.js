export function delay(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

// Simulated network latency: small configurable range
export function simLatency(min = 180, max = 420) {
  const ms = Math.floor(min + Math.random() * (max - min));
  return delay(ms).then(() => ms);
}

let reqCounter = 0;
let toolCounter = 0;

export function genRequestId() {
  reqCounter += 1;
  const y = new Date().getFullYear();
  return `REQ-${y}-${String(reqCounter).padStart(3, "0")}`;
}

export function genToolCallId() {
  toolCounter += 1;
  return `TOOL-${String(toolCounter).padStart(3, "0")}`;
}

export function genAppId(prefix) {
  const n = Math.floor(10000 + Math.random() * 90000);
  const y = new Date().getFullYear();
  return `${prefix}-${y}-${n}`;
}

export function nowIso() {
  return new Date().toISOString();
}

export function nowTime() {
  return new Date().toLocaleTimeString("en-IN", { hour12: false });
}
