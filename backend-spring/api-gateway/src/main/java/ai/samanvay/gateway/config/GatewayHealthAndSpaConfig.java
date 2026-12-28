package ai.samanvay.gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

import static org.springframework.web.reactive.function.server.RequestPredicates.GET;

@Configuration
public class GatewayHealthAndSpaConfig {

    @RestController
    public static class HealthController {
        @GetMapping({"/api/health", "/actuator/health"})
        public Map<String, Object> health() {
            return Map.of("ok", true, "status", "UP", "service", "api-gateway", "mode", "Demo - Simulated Government Services");
        }
    }

    @Bean
    public RouterFunction<ServerResponse> frontendStaticRouter(
            @Value("${samanvay.frontend-dist:../frontend/dist}") String frontendDist) {
        Path distPath = Paths.get(frontendDist).toAbsolutePath().normalize();
        if (!Files.exists(distPath)) {
            Path alt = Paths.get("frontend/dist").toAbsolutePath().normalize();
            if (Files.exists(alt)) distPath = alt;
        }
        final Path resolvedDist = distPath;
        if (!Files.exists(resolvedDist) || !Files.exists(resolvedDist.resolve("index.html"))) {
            return RouterFunctions.route(GET("/__unused__"), req -> ServerResponse.notFound().build());
        }

        Resource indexHtml = new FileSystemResource(resolvedDist.resolve("index.html"));
        return RouterFunctions
                .resources("/**", new FileSystemResource(resolvedDist + "/"))
                .andRoute(GET("/{path:^(?!api).*$}/**"), req -> ServerResponse.ok().contentType(MediaType.TEXT_HTML).bodyValue(indexHtml))
                .andRoute(GET("/"), req -> ServerResponse.ok().contentType(MediaType.TEXT_HTML).bodyValue(indexHtml));
    }
}
