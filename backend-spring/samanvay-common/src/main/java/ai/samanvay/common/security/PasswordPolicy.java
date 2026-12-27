package ai.samanvay.common.security;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Enforces a strong password policy for all new accounts and password changes.
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 8;
    public static final int MAX_LENGTH = 128;

    private static final Pattern UPPER = Pattern.compile("[A-Z]");
    private static final Pattern LOWER = Pattern.compile("[a-z]");
    private static final Pattern DIGIT = Pattern.compile("[0-9]");
    private static final Pattern SPECIAL = Pattern.compile("[^A-Za-z0-9\\s]");

    private PasswordPolicy() {}

    public static List<String> validate(String password) {
        List<String> errors = new ArrayList<>();
        if (password == null || password.isEmpty()) {
            errors.add("Password is required.");
            return errors;
        }
        if (password.length() < MIN_LENGTH) {
            errors.add("Password must be at least " + MIN_LENGTH + " characters long.");
        }
        if (password.length() > MAX_LENGTH) {
            errors.add("Password must not exceed " + MAX_LENGTH + " characters.");
        }
        if (!UPPER.matcher(password).find()) {
            errors.add("Password must contain at least one uppercase letter.");
        }
        if (!LOWER.matcher(password).find()) {
            errors.add("Password must contain at least one lowercase letter.");
        }
        if (!DIGIT.matcher(password).find()) {
            errors.add("Password must contain at least one digit.");
        }
        if (!SPECIAL.matcher(password).find()) {
            errors.add("Password must contain at least one special character.");
        }
        return errors;
    }

    public static boolean isValid(String password) {
        return validate(password).isEmpty();
    }
}
