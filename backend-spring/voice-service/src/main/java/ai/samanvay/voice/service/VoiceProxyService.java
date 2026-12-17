package ai.samanvay.voice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class VoiceProxyService {

    private final String voiceUrl;
    private final Path voiceDir;
    private final RestClient restClient;
    private volatile Process voiceProcess;

    public VoiceProxyService(
            @Value("${samanvay.voice-url:http://127.0.0.1:8001}") String voiceUrl,
            @Value("${samanvay.voice-dir:../backend/voice}") String voiceDirStr) {
        this.voiceUrl = voiceUrl.replaceAll("/+$", "");
        Path p = Paths.get(voiceDirStr).toAbsolutePath().normalize();
        if (!Files.exists(p)) {
            Path alt = Paths.get("backend/voice").toAbsolutePath().normalize();
            if (Files.exists(alt)) p = alt;
        }
        this.voiceDir = p;
        this.restClient = RestClient.builder().baseUrl(this.voiceUrl).build();
    }

    private Path findVoicePython() {
        List<Path> candidates = List.of(
                voiceDir.resolve(".venv/Scripts/python.exe"),
                voiceDir.resolve(".venv/bin/python")
        );
        return candidates.stream().filter(Files::exists).findFirst().orElse(null);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> pingVoice() {
        try {
            return restClient.get().uri("/health").retrieve().body(Map.class);
        } catch (Exception e) {
            return null;
        }
    }

    public synchronized Map<String, Object> ensureVoiceService() {
        Map<String, Object> existing = pingVoice();
        if (existing != null) return existing;

        Path pythonExe = findVoicePython();
        Path script = voiceDir.resolve("voice_server.py");
        if (pythonExe == null || !Files.exists(script)) {
            throw new IllegalStateException("Local voice service is not running and backend/voice/.venv was not found.");
        }

        try {
            if (voiceProcess == null || !voiceProcess.isAlive()) {
                ProcessBuilder pb = new ProcessBuilder(pythonExe.toString(), script.toString());
                pb.directory(voiceDir.toFile());
                pb.redirectErrorStream(true);
                voiceProcess = pb.start();
            }
            long deadline = System.currentTimeMillis() + 15000L;
            while (System.currentTimeMillis() < deadline) {
                Map<String, Object> health = pingVoice();
                if (health != null) return health;
                Thread.sleep(400);
            }
            throw new IllegalStateException("Timed out waiting for local voice service on " + voiceUrl);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while starting voice service");
        } catch (Exception e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    public Map<String, Object> checkVoiceHealth() {
        Map<String, Object> health = pingVoice();
        if (health != null) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("available", true);
            out.put("url", voiceUrl);
            out.putAll(health);
            return out;
        }
        boolean installed = findVoicePython() != null && Files.exists(voiceDir.resolve("voice_server.py"));
        return Map.of("available", false, "url", voiceUrl, "installed", installed);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> transcribeAudio(byte[] bytes, String filename, String contentType) {
        ensureVoiceService();
        MultipartBodyBuilder mb = new MultipartBodyBuilder();
        mb.part("audio", new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename != null ? filename : "recording.webm";
            }
        }).contentType(MediaType.parseMediaType(contentType != null ? contentType : "audio/webm"));

        return restClient.post()
                .uri("/stt")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(mb.build())
                .retrieve()
                .body(Map.class);
    }

    public byte[] synthesizeSpeech(String text, int rate) {
        ensureVoiceService();
        return restClient.post()
                .uri("/tts")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("text", text, "rate", rate))
                .retrieve()
                .body(byte[].class);
    }
}
