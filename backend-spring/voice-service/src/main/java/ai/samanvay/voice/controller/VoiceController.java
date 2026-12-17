package ai.samanvay.voice.controller;

import ai.samanvay.voice.service.VoiceProxyService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class VoiceController {

    private final VoiceProxyService voiceService;

    public VoiceController(VoiceProxyService voiceService) {
        this.voiceService = voiceService;
    }

    @GetMapping("/actuator/health")
    public Map<String, Object> health() {
        return Map.of("status", "UP", "service", "voice-service");
    }

    @GetMapping("/api/voice/health")
    public Map<String, Object> checkHealth() {
        return voiceService.checkVoiceHealth();
    }

    @PostMapping(value = "/api/voice/transcribe", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> transcribe(@RequestPart(value = "audio", required = false) MultipartFile audio) {
        try {
            if (audio == null || audio.isEmpty()) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                        .body(Map.of("success", false, "error", "Audio file is required"));
            }
            Map<String, Object> result = voiceService.transcribeAudio(
                    audio.getBytes(),
                    audio.getOriginalFilename(),
                    audio.getContentType()
            );
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("success", true);
            if (result != null) out.putAll(result);
            return ResponseEntity.ok(out);
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "error", e.getMessage() != null ? e.getMessage() : "Voice transcription failed"));
        }
    }

    @PostMapping("/api/voice/speak")
    public ResponseEntity<?> speak(@RequestBody(required = false) Map<String, Object> body) {
        try {
            Object textObj = body != null ? body.get("text") : null;
            if (!(textObj instanceof String text) || text.trim().isEmpty()) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                        .body(Map.of("success", false, "error", "text (string) required"));
            }
            int rate = body.get("rate") instanceof Number n ? n.intValue() : 175;
            byte[] wav = voiceService.synthesizeSpeech(text.trim(), rate);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_TYPE, "audio/wav")
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(wav);
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "error", e.getMessage() != null ? e.getMessage() : "Voice synthesis failed"));
        }
    }
}
