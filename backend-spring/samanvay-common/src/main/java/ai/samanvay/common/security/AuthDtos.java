package ai.samanvay.common.security;

import java.util.List;
import java.util.Set;

/**
 * Clean DTOs for authentication API responses (never expose database entities or password hashes).
 */
public final class AuthDtos {

    private AuthDtos() {}

    public record UserDto(
            String id,
            String citizenId,
            String fullName,
            String name,
            String email,
            String phone,
            String accountStatus,
            Set<String> roles,
            String role,
            String city,
            String state,
            String createdAt,
            String updatedAt
    ) {}

    public record AuthTokenResponse(
            boolean success,
            String tokenType,
            String accessToken,
            String token,
            String refreshToken,
            long expiresIn,
            String expiresAt,
            UserDto user
    ) {}

    public record ErrorDetail(String code, String message, List<String> details) {
        public ErrorDetail(String code, String message) {
            this(code, message, null);
        }
    }

    public record ApiErrorResponse(boolean success, ErrorDetail error) {
        public static ApiErrorResponse of(String code, String message) {
            return new ApiErrorResponse(false, new ErrorDetail(code, message));
        }

        public static ApiErrorResponse of(String code, String message, List<String> details) {
            return new ApiErrorResponse(false, new ErrorDetail(code, message, details));
        }
    }
}
