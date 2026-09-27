// Verification Result Normalizer — maps raw verification output into the Canonical Zod Contract
import { verificationResultSchema } from "./schemas.js";

const CHECK_KEY_MAP = {
  file_validity: "fileValidity",
  fileValidity: "fileValidity",
  document_type: "documentType",
  documentType: "documentType",
  required_fields: "requiredFields",
  requiredFields: "requiredFields",
  field_formats: "fieldFormats",
  fieldFormats: "fieldFormats",
  citizen_id_match: "citizenIdMatch",
  citizenIdMatch: "citizenIdMatch",
  name_match: "nameMatch",
  nameMatch: "nameMatch",
  address_consistency: "addressConsistency",
  addressConsistency: "addressConsistency",
  validity_period: "validityPeriod",
  validityPeriod: "validityPeriod",
};

export function buildVerificationResult({
  verificationId,
  requestId,
  file,
  documentType = "UNKNOWN",
  fields = {},
  verification = {},
  metadata = {},
}) {
  // Normalize checks to standard camelCase keys and valid statuses
  const normalizedChecks = {
    fileValidity: "PASS",
    documentType: "PASS",
    requiredFields: "PASS",
    fieldFormats: "PASS",
    citizenIdMatch: "PASS",
    nameMatch: "PASS",
    addressConsistency: "PASS",
    validityPeriod: "PASS",
  };

  if (Array.isArray(verification.checks)) {
    for (const chk of verification.checks) {
      const canonicalKey = CHECK_KEY_MAP[chk.name] || chk.name;
      if (canonicalKey in normalizedChecks) {
        normalizedChecks[canonicalKey] = chk.status;
      }
    }
  } else if (verification.checks && typeof verification.checks === "object") {
    for (const [key, val] of Object.entries(verification.checks)) {
      const canonicalKey = CHECK_KEY_MAP[key] || key;
      if (canonicalKey in normalizedChecks) {
        normalizedChecks[canonicalKey] = typeof val === "string" ? val : val?.status || "PASS";
      }
    }
  }

  // Ensure fieldFormats check reflects schema validity if not explicitly present
  if (normalizedChecks.requiredFields === "FAIL" && normalizedChecks.fieldFormats === "PASS") {
    // If required fields failed due to type/format, reflect accordingly
    normalizedChecks.fieldFormats = "FAIL";
  }

  const rawConfidence = verification.processingConfidence ?? verification.confidence ?? 0;
  // Clamp between 0 and 1
  const processingConfidence = Math.min(1, Math.max(0, Math.round(rawConfidence * 100) / 100));

  // Determine standard parser name based on actual mime/ext
  const fileName = file?.originalname || metadata?.fileName || "unknown";
  const mimeType = file?.mimetype || metadata?.mimeType || "application/octet-stream";
  const ext = fileName.split(".").pop().toLowerCase();

  let parserName = "txt-reader";
  if (mimeType === "application/pdf" || ext === "pdf") {
    parserName = "pdf-parse";
  } else if (mimeType.startsWith("image/") || ["png", "jpg", "jpeg"].includes(ext)) {
    parserName = "simulated-ocr";
  }

  const rawResult = {
    verificationId: verificationId || `VER-${new Date().getFullYear()}-${Math.floor(10000 + Math.random() * 90000)}`,
    requestId: requestId || `REQ-${new Date().getFullYear()}-${Math.floor(1000 + Math.random() * 9000)}`,

    document: {
      fileName,
      mimeType,
      documentType: documentType || "UNKNOWN",
    },

    status: verification.status || "INVALID",

    simulated: true,

    processingConfidence,

    checks: normalizedChecks,

    fields: fields || {},

    errors: verification.errors || [],

    warnings: verification.warnings || [],

    metadata: {
      parser: metadata.parser || parserName,
      classifier: metadata.classifier || "deterministic",
      verificationEngine: metadata.verificationEngine || "rule-based",
      verifiedAt: metadata.verifiedAt || new Date().toISOString(),
    },
  };

  // Safe Zod parse to guarantee canonical contract compliance
  const parsed = verificationResultSchema.safeParse(rawResult);
  if (!parsed.success) {
    const errorMessages = parsed.error.issues?.map((i) => `${i.path.join(".")}: ${i.message}`).join(", ");
    throw new Error(`Verification result failed canonical contract validation: ${errorMessages}`);
  }

  return parsed.data;
}
