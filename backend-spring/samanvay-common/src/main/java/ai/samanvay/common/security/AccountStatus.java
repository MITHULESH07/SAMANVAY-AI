package ai.samanvay.common.security;

public enum AccountStatus {
    ACTIVE,
    DISABLED,
    LOCKED;

    public static AccountStatus fromString(String value) {
        if (value == null || value.isBlank()) {
            return ACTIVE;
        }
        try {
            return AccountStatus.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return DISABLED;
        }
    }
}
