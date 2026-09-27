// Verification Policy — Consumer contract functions for other agents, MCP tools, and workflows

/**
 * Returns true if the document has been verified as VALID.
 * @param {object} verificationResult - Canonical verificationResult object
 * @returns {boolean}
 */
export function isDocumentValid(verificationResult) {
  if (!verificationResult || typeof verificationResult !== "object") return false;
  return verificationResult.status === "VALID";
}

/**
 * Returns true if the document verification flagged warnings or needs manual inspection.
 * @param {object} verificationResult - Canonical verificationResult object
 * @returns {boolean}
 */
export function requiresManualReview(verificationResult) {
  if (!verificationResult || typeof verificationResult !== "object") return false;
  return verificationResult.status === "REVIEW_REQUIRED";
}

/**
 * Returns true only when the document is VALID and permitted to proceed into government workflows.
 * @param {object} verificationResult - Canonical verificationResult object
 * @returns {boolean}
 */
export function canProceedWithService(verificationResult) {
  if (!verificationResult || typeof verificationResult !== "object") return false;
  return verificationResult.status === "VALID";
}
