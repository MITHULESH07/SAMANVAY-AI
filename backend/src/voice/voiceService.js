import { spawn } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = path.resolve(__dirname, "../..");
const VOICE_DIR = path.join(BACKEND_ROOT, "voice");
const VOICE_SCRIPT = path.join(VOICE_DIR, "voice_server.py");
const VOICE_URL = (process.env.VOICE_SERVICE_URL || "http://127.0.0.1:8001").replace(/\/$/, "");

let spawnPromise = null;
let voiceProc = null;

function findVoicePython() {
  const candidates = [
    path.join(VOICE_DIR, ".venv", "Scripts", "python.exe"),
    path.join(VOICE_DIR, ".venv", "bin", "python"),
  ];
  return candidates.find((p) => fs.existsSync(p)) || null;
}

async function pingVoice() {
  try {
    const res = await fetch(`${VOICE_URL}/health`, { signal: AbortSignal.timeout(1500) });
    if (!res.ok) return null;
    return await res.json();
  } catch {
    return null;
  }
}

export async function ensureVoiceService() {
  const existing = await pingVoice();
  if (existing) return existing;

  if (spawnPromise) return spawnPromise;

  spawnPromise = (async () => {
    const pythonExe = findVoicePython();
    if (!pythonExe || !fs.existsSync(VOICE_SCRIPT)) {
      throw new Error("Local voice service is not running and backend/voice/.venv was not found.");
    }

    if (!voiceProc || voiceProc.exitCode !== null) {
      voiceProc = spawn(pythonExe, [VOICE_SCRIPT], {
        cwd: VOICE_DIR,
        stdio: ["ignore", "pipe", "pipe"],
        windowsHide: true,
      });
      voiceProc.stdout?.on("data", (d) => process.stdout.write(`[voice] ${d}`));
      voiceProc.stderr?.on("data", (d) => process.stderr.write(`[voice] ${d}`));
      voiceProc.on("exit", () => {
        voiceProc = null;
      });
    }

    const deadline = Date.now() + 15000;
    while (Date.now() < deadline) {
      const health = await pingVoice();
      if (health) return health;
      await new Promise((r) => setTimeout(r, 400));
    }
    throw new Error("Timed out waiting for local voice service on " + VOICE_URL);
  })();

  try {
    return await spawnPromise;
  } finally {
    spawnPromise = null;
  }
}

export async function checkVoiceHealth() {
  const health = await pingVoice();
  if (health) return { available: true, url: VOICE_URL, ...health };
  return {
    available: false,
    url: VOICE_URL,
    installed: Boolean(findVoicePython() && fs.existsSync(VOICE_SCRIPT)),
  };
}

export async function transcribeAudio(buffer, filename = "recording.webm", mimetype = "audio/webm") {
  await ensureVoiceService();

  const form = new FormData();
  const blob = new Blob([buffer], { type: mimetype || "audio/webm" });
  form.append("audio", blob, filename || "recording.webm");

  const res = await fetch(`${VOICE_URL}/stt`, {
    method: "POST",
    body: form,
    signal: AbortSignal.timeout(120000),
  });

  if (!res.ok) {
    const detail = await res.text().catch(() => "");
    throw new Error(detail || `STT service error (HTTP ${res.status})`);
  }
  return res.json();
}

export async function synthesizeSpeech(text, rate = 175) {
  await ensureVoiceService();

  const res = await fetch(`${VOICE_URL}/tts`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ text, rate }),
    signal: AbortSignal.timeout(60000),
  });

  if (!res.ok) {
    const detail = await res.text().catch(() => "");
    throw new Error(detail || `TTS service error (HTTP ${res.status})`);
  }
  const arrayBuf = await res.arrayBuffer();
  return Buffer.from(arrayBuf);
}
