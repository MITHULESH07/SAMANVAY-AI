/**
 * Phase 7.8 (F-76-08): Deterministic, role-aware post-login redirect helper.
 *
 * Security rules:
 * - Always derives destination from trusted server-returned role claims, never client input.
 * - Precedence for multi-role accounts: ADMIN -> /admin, OPERATOR -> /admin/queue, CITIZEN -> /citizen.
 * - Validates optional `requestedFrom` strictly as a same-origin relative path (prevents open redirects)
 *   and allows it only if permitted for the user's trusted role set.
 */

export function extractRolesFromAuthResponse(res) {
  const raw = Array.isArray(res?.roles)
    ? res.roles
    : Array.isArray(res?.user?.roles)
      ? res.user.roles
      : []
  return raw.map((r) => String(r).trim().toUpperCase()).filter(Boolean)
}

export function isSafeInternalPath(path) {
  if (typeof path !== "string") return false
  const trimmed = path.trim()
  if (!trimmed.startsWith("/")) return false
  if (trimmed.startsWith("//")) return false
  if (trimmed.includes("\\") || trimmed.includes("://") || /[\r\n\0]/.test(trimmed)) return false
  return true
}

export function isPathAllowedForRoles(path, roles) {
  if (!isSafeInternalPath(path)) return false
  const isAdmin = roles.includes("ADMIN")
  const isOperator = roles.includes("OPERATOR")
  const isCitizen = roles.includes("CITIZEN")

  if (path === "/login" || path === "/admin/login") return false
  if (path.startsWith("/admin")) {
    return isAdmin || isOperator
  }
  if (path.startsWith("/citizen")) {
    return isCitizen || isAdmin || isOperator
  }
  return path === "/"
}

export function resolvePostLoginRoute(rolesInput, requestedFrom = null) {
  const roles = Array.isArray(rolesInput)
    ? rolesInput.map((r) => String(r).trim().toUpperCase())
    : []

  if (requestedFrom && isPathAllowedForRoles(requestedFrom, roles)) {
    return requestedFrom.trim()
  }
  if (roles.includes("ADMIN")) {
    return "/admin"
  }
  if (roles.includes("OPERATOR")) {
    return "/admin/queue"
  }
  return "/citizen"
}
