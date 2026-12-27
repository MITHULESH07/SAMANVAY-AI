package ai.samanvay.common.security;

public enum Role {
    CITIZEN,
    OPERATOR,
    ADMIN;

    public static Role fromString(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().toUpperCase();
        if (normalized.startsWith("ROLE_")) {
            normalized = normalized.substring(5);
        }
        try {
            return Role.valueOf(normalized);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public String asAuthority() {
        return "ROLE_" + name();
    }
}
