package ai.samanvay.common.security;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.*;

/**
 * Shared production fail-fast cookie, CORS, and transport-security validation (PR-1.3 / PRA-006).
 *
 * Reuses {@link SecretValidation#isProductionProfile(String[])} so profile semantics stay unified
 * across all microservices. Under prod/production profiles:
 * - COOKIE_SECURE MUST be true (never derived from client-controlled X-Forwarded-Proto headers).
 * - CORS_ALLOWED_ORIGINS MUST be explicitly configured with normalized HTTPS origins only
 *   (no wildcards, patterns, localhost/loopback, HTTP, userinfo, paths, queries, or fragments).
 *
 * Under local development, QA, and test profiles, existing localhost and COOKIE_SECURE=false
 * behavior is preserved.
 */
public final class TransportSecurityValidation {

    private TransportSecurityValidation() {}

    public static boolean validateCookieSecure(boolean cookieSecure, String[] activeProfiles, String serviceName) {
        if (SecretValidation.isProductionProfile(activeProfiles) && !cookieSecure) {
            throw new IllegalStateException(
                    "SECURITY [" + serviceName + "]: COOKIE_SECURE must be true in production profiles.");
        }
        return cookieSecure;
    }

    public static List<String> validateAndNormalizeCorsOrigins(
            String rawOrigins, String[] activeProfiles, String serviceName) {
        boolean isProd = SecretValidation.isProductionProfile(activeProfiles);
        String source = rawOrigins == null ? "" : rawOrigins.trim();

        if (source.isEmpty()) {
            if (isProd) {
                throw new IllegalStateException(
                        "SECURITY [" + serviceName + "]: CORS_ALLOWED_ORIGINS must be explicitly configured in production profiles.");
            }
            return List.of();
        }

        List<String> normalized = new ArrayList<>();
        for (String entry : source.split(",")) {
            String trimmed = entry.trim();
            if (trimmed.isEmpty()) continue;

            // Never permit bare wildcard origins with credentialed CORS in ANY environment
            if ("*".equals(trimmed) || trimmed.contains("*")) {
                throw new IllegalStateException(
                        "SECURITY [" + serviceName + "]: Wildcard CORS origin or pattern '" + trimmed
                                + "' is prohibited with credentialed requests.");
            }

            if (isProd) {
                normalized.add(validateStrictProductionOrigin(trimmed, serviceName));
            } else {
                normalized.add(stripTrailingSlash(trimmed));
            }
        }

        if (isProd && normalized.isEmpty()) {
            throw new IllegalStateException(
                    "SECURITY [" + serviceName + "]: CORS_ALLOWED_ORIGINS must contain at least one valid HTTPS origin in production profiles.");
        }
        return Collections.unmodifiableList(normalized);
    }

    private static String validateStrictProductionOrigin(String origin, String serviceName) {
        URI uri;
        try {
            uri = new URI(origin);
        } catch (URISyntaxException e) {
            throw new IllegalStateException(
                    "SECURITY [" + serviceName + "]: Malformed CORS origin in production profile.");
        }

        String scheme = uri.getScheme();
        if (scheme == null || !"https".equalsIgnoreCase(scheme)) {
            throw new IllegalStateException(
                    "SECURITY [" + serviceName + "]: Production CORS origin must use HTTPS scheme.");
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalStateException(
                    "SECURITY [" + serviceName + "]: Production CORS origin must not contain user information.");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalStateException(
                    "SECURITY [" + serviceName + "]: Production CORS origin must not contain query strings or fragments.");
        }
        String rawPath = uri.getRawPath();
        if (rawPath != null && !rawPath.isEmpty() && !"/".equals(rawPath)) {
            throw new IllegalStateException(
                    "SECURITY [" + serviceName + "]: Production CORS origin must not contain a path component.");
        }

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalStateException(
                    "SECURITY [" + serviceName + "]: Production CORS origin must specify a valid host.");
        }

        String lowerHost = host.toLowerCase(Locale.ROOT);
        if (isLoopbackOrLocalhost(lowerHost)) {
            throw new IllegalStateException(
                    "SECURITY [" + serviceName + "]: Localhost or loopback CORS origins are prohibited in production profiles.");
        }

        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > 65535)) {
            throw new IllegalStateException(
                    "SECURITY [" + serviceName + "]: Production CORS origin port must be between 1 and 65535.");
        }
        if (port == -1 || port == 443) {
            return "https://" + lowerHost;
        }
        return "https://" + lowerHost + ":" + port;
    }

    private static boolean isLoopbackOrLocalhost(String lowerHost) {
        // Strip trailing DNS root dot(s) so "localhost." and "sub.localhost." are caught
        String host = lowerHost.replaceAll("\\.+$", "");
        if ("localhost".equals(host) || host.endsWith(".localhost")) {
            return true;
        }
        // Unwrap IPv6 brackets for InetAddress parsing
        String ipCandidate = (host.startsWith("[") && host.endsWith("]"))
                ? host.substring(1, host.length() - 1)
                : host;
        if ("0.0.0.0".equals(ipCandidate) || "::1".equals(ipCandidate) || "::".equals(ipCandidate)) {
            return true;
        }
        // Pure IPv4 or IPv6 literal check via InetAddress (no DNS resolution triggered for literals)
        if (isIpLiteral(ipCandidate)) {
            try {
                InetAddress addr = InetAddress.getByName(ipCandidate);
                if (addr.isLoopbackAddress() || addr.isAnyLocalAddress() || addr.isLinkLocalAddress()) {
                    return true;
                }
            } catch (UnknownHostException ignored) {
                return true; // Fail closed on unparseable IP literal
            }
        }
        return false;
    }

    private static boolean isIpLiteral(String s) {
        if (s.isEmpty()) return false;
        if (s.indexOf(':') >= 0) {
            // IPv6 literal characters only (hex, colon, dot for IPv4-mapped IPv6)
            return s.matches("[0-9a-fA-F:.]+");
        }
        // IPv4 dotted-quad characters only
        return s.matches("[0-9.]+");
    }

    private static String stripTrailingSlash(String s) {
        return s.replaceAll("/+$", "");
    }
}
