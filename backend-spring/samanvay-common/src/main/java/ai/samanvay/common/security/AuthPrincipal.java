package ai.samanvay.common.security;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Immutable authenticated principal extracted strictly from verified JWT claims.
 * Never constructed from untrusted request bodies or client headers.
 */
public record AuthPrincipal(
        String userId,
        String email,
        String fullName,
        Set<String> roles,
        String jti,
        String issuer,
        long expiresAtEpochSeconds
) {
    public AuthPrincipal {
        roles = roles == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(roles));
    }

    public boolean hasRole(Role role) {
        if (role == null) return false;
        return roles.contains(role.name()) || roles.contains(role.asAuthority());
    }

    public boolean hasAnyRole(Role... targetRoles) {
        if (targetRoles == null) return false;
        for (Role r : targetRoles) {
            if (hasRole(r)) return true;
        }
        return false;
    }

    public boolean isAdmin() {
        return hasRole(Role.ADMIN);
    }

    public boolean isOperator() {
        return hasRole(Role.OPERATOR);
    }

    public boolean isCitizen() {
        return hasRole(Role.CITIZEN);
    }

    public boolean isOwner(String citizenId) {
        return userId != null && !userId.isBlank() && userId.equals(citizenId);
    }

    public String primaryRole() {
        if (isAdmin()) return Role.ADMIN.name();
        if (isOperator()) return Role.OPERATOR.name();
        if (isCitizen()) return Role.CITIZEN.name();
        return roles.stream().findFirst().orElse(Role.CITIZEN.name());
    }

    public static Set<String> normalizeRoles(Collection<String> raw) {
        Set<String> out = new LinkedHashSet<>();
        if (raw == null) return out;
        for (String r : raw) {
            Role parsed = Role.fromString(r);
            if (parsed != null) out.add(parsed.name());
        }
        return out;
    }
}
