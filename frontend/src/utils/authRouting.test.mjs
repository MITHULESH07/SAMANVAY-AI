import test from "node:test"
import assert from "node:assert/strict"
import {
  extractRolesFromAuthResponse,
  isSafeInternalPath,
  resolvePostLoginRoute,
} from "./authRouting.js"

test("CITIZEN lands on /citizen", () => {
  assert.equal(resolvePostLoginRoute(["CITIZEN"]), "/citizen")
})

test("OPERATOR lands on /admin/queue", () => {
  assert.equal(resolvePostLoginRoute(["OPERATOR"]), "/admin/queue")
})

test("ADMIN lands on /admin", () => {
  assert.equal(resolvePostLoginRoute(["ADMIN"]), "/admin")
})

test("multi-role accounts resolve deterministically", () => {
  assert.equal(resolvePostLoginRoute(["CITIZEN", "OPERATOR"]), "/admin/queue")
  assert.equal(resolvePostLoginRoute(["CITIZEN", "OPERATOR", "ADMIN"]), "/admin")
})

test("open redirects are strictly rejected", () => {
  for (const evil of [
    "https://evil.example/phish",
    "//evil.example/phish",
    "/\\evil.example",
    "javascript:alert(1)",
    "/login",
    "/admin/login",
  ]) {
    assert.equal(resolvePostLoginRoute(["CITIZEN"], evil), "/citizen")
    assert.equal(resolvePostLoginRoute(["OPERATOR"], evil), "/admin/queue")
  }
  assert.equal(isSafeInternalPath("https://evil.com"), false)
  assert.equal(isSafeInternalPath("//evil.com"), false)
  assert.equal(isSafeInternalPath("/citizen/applications"), true)
})

test("unauthorized requested path falls back to role workspace", () => {
  assert.equal(resolvePostLoginRoute(["CITIZEN"], "/admin/queue"), "/citizen")
  assert.equal(resolvePostLoginRoute(["CITIZEN"], "/admin"), "/citizen")
})

test("authorized requested path is preserved", () => {
  assert.equal(resolvePostLoginRoute(["CITIZEN"], "/citizen/applications"), "/citizen/applications")
  assert.equal(resolvePostLoginRoute(["OPERATOR"], "/admin/queue"), "/admin/queue")
  assert.equal(resolvePostLoginRoute(["ADMIN"], "/admin/audit-logs"), "/admin/audit-logs")
})

test("extractRolesFromAuthResponse normalizes top-level and nested roles", () => {
  assert.deepEqual(extractRolesFromAuthResponse({ roles: ["operator"] }), ["OPERATOR"])
  assert.deepEqual(extractRolesFromAuthResponse({ user: { roles: ["admin", "citizen"] } }), ["ADMIN", "CITIZEN"])
  assert.deepEqual(extractRolesFromAuthResponse({}), [])
})
