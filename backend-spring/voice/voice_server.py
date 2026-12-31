import os
import tempfile
import threading
from pathlib import Path

from fastapi import FastAPI, File, HTTPException, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import Response
from pydantic import BaseModel

app = FastAPI(title="Samanvay Local Voice Service")
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)

WHISPER_MODEL = os.getenv("WHISPER_MODEL", "base")
WHISPER_DEVICE = os.getenv("WHISPER_DEVICE", "cpu")
WHISPER_COMPUTE = os.getenv("WHISPER_COMPUTE", "int8")

_whisper_model = None
_whisper_lock = threading.Lock()
_tts_lock = threading.Lock()


def get_whisper_model():
    global _whisper_model
    if _whisper_model is None:
        with _whisper_lock:
            if _whisper_model is None:
                from faster_whisper import WhisperModel

                _whisper_model = WhisperModel(
                    WHISPER_MODEL,
                    device=WHISPER_DEVICE,
                    compute_type=WHISPER_COMPUTE,
                )
    return _whisper_model


class TtsRequest(BaseModel):
    text: str
    rate: int = 175


@app.get("/health")
def health():
    return {
        "ok": True,
        "stt": "faster-whisper",
        "model": WHISPER_MODEL,
        "whisperLoaded": _whisper_model is not None,
        "tts": "pyttsx3",
    }


@app.post("/stt")
async def speech_to_text(audio: UploadFile = File(...)):
    suffix = Path(audio.filename or "recording.webm").suffix or ".webm"
    data = await audio.read()
    if not data:
        raise HTTPException(status_code=400, detail="Empty audio file")

    tmp_path = None
    try:
        with tempfile.NamedTemporaryFile(delete=False, suffix=suffix) as tmp:
            tmp.write(data)
            tmp_path = tmp.name

        model = get_whisper_model()
        segments, info = model.transcribe(tmp_path, beam_size=5, vad_filter=True)
        text = " ".join(seg.text.strip() for seg in segments if seg.text.strip()).strip()
        return {
            "text": text,
            "language": getattr(info, "language", None),
            "duration": getattr(info, "duration", None),
        }
    except Exception as exc:
        raise HTTPException(status_code=500, detail=f"Transcription failed: {exc}") from exc
    finally:
        if tmp_path and os.path.exists(tmp_path):
            try:
                os.remove(tmp_path)
            except OSError:
                pass


def _synthesize_wav(text: str, rate: int) -> bytes:
    import pyttsx3

    coinit = False
    try:
        import pythoncom

        pythoncom.CoInitialize()
        coinit = True
    except ImportError:
        pass

    tmp_path = None
    try:
        with tempfile.NamedTemporaryFile(delete=False, suffix=".wav") as tmp:
            tmp_path = tmp.name

        engine = pyttsx3.init()
        engine.setProperty("rate", max(100, min(260, rate)))
        engine.save_to_file(text, tmp_path)
        engine.runAndWait()
        engine.stop()

        wav_bytes = Path(tmp_path).read_bytes()
        if not wav_bytes:
            raise RuntimeError("TTS engine produced empty audio")
        return wav_bytes
    finally:
        if tmp_path and os.path.exists(tmp_path):
            try:
                os.remove(tmp_path)
            except OSError:
                pass
        if coinit:
            try:
                import pythoncom

                pythoncom.CoUninitialize()
            except Exception:
                pass


@app.post("/tts")
def text_to_speech(req: TtsRequest):
    text = (req.text or "").strip()
    if not text:
        raise HTTPException(status_code=400, detail="text is required")

    with _tts_lock:
        try:
            wav_bytes = _synthesize_wav(text, req.rate)
            return Response(content=wav_bytes, media_type="audio/wav")
        except Exception as exc:
            raise HTTPException(status_code=500, detail=f"TTS failed: {exc}") from exc


if __name__ == "__main__":
    import uvicorn

    host = os.getenv("VOICE_HOST", "127.0.0.1")
    port = int(os.getenv("VOICE_PORT", "8001"))
    uvicorn.run(app, host=host, port=port)
