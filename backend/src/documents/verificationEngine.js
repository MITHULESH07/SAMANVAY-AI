// Verification Engine — performs deterministic validation and profile matching
import { DOCUMENT_TYPES, validateDocumentSchema } from "./schemas.js";
import { citizen as defaultCitizen } from "../data/mockData.js";

export function runVerificationEngine({
  documentType,
  fields,
  targetCitizen = defaultCitizen,
  classificationConfidence = 0.95,
}) {
  const checks = [];
  const errors = [];
  const warnings = [];

  // Check 1: Document Type Recognized
  if (!documentType || documentType === DOCUMENT_TYPES.UNKNOWN) {
    checks.push({ name: "document_type", status: "FAIL", detail: "Unrecognized document format" });
    errors.push("Document type could not be identified as a supported government document.");
  } else {
    checks.push({ name: "document_type", status: "PASS", detail: `Identified as ${documentType}` });
  }

  // Check 2: Schema / Required Fields Validation
  const schemaValidation = validateDocumentSchema(documentType, fields);
  if (!schemaValidation.valid) {
    checks.push({ name: "required_fields", status: "FAIL", detail: "Missing or invalid required fields" });
    errors.push(...schemaValidation.errors);
  } else {
    checks.push({ name: "required_fields", status: "PASS", detail: "All required fields present and valid" });
  }

  // Check 3: Citizen ID Match
  const docCitizenId = fields.citizenId;
  if (!docCitizenId) {
    checks.push({ name: "citizen_id_match", status: "FAIL", detail: "Citizen ID missing in document" });
  } else if (docCitizenId.toUpperCase() !== (targetCitizen?.id || "").toUpperCase()) {
    checks.push({
      name: "citizen_id_match",
      status: "FAIL",
      detail: `Citizen ID mismatch: expected ${targetCitizen?.id}, found ${docCitizenId}`,
    });
    errors.push(`Citizen ID on document (${docCitizenId}) does not match your profile (${targetCitizen?.id}).`);
  } else {
    checks.push({ name: "citizen_id_match", status: "PASS", detail: `Matched citizen ID (${docCitizenId})` });
  }

  // Check 4: Citizen Name Match
  const docName = fields.name || fields.consumerName;
  if (!docName) {
    checks.push({ name: "name_match", status: "FAIL", detail: "Name missing in document" });
  } else {
    const normDocName = docName.toLowerCase().replace(/[^a-z]/g, "");
    const normProfileName = (targetCitizen?.name || "").toLowerCase().replace(/[^a-z]/g, "");

    if (normDocName.includes(normProfileName) || normProfileName.includes(normDocName)) {
      checks.push({ name: "name_match", status: "PASS", detail: `Name matches profile (${docName})` });
    } else {
      checks.push({
        name: "name_match",
        status: "FAIL",
        detail: `Name mismatch: expected ${targetCitizen?.name}, found ${docName}`,
      });
      errors.push(`Name on document (${docName}) does not match your profile (${targetCitizen?.name}).`);
    }
  }

  // Check 5: Address Consistency
  if (fields.address || fields.city) {
    const docAddress = (fields.address || fields.city || "").toLowerCase();
    const profileCity = (targetCitizen?.city || "Chennai").toLowerCase();
    const profileState = (targetCitizen?.state || "Tamil Nadu").toLowerCase();

    if (docAddress.includes(profileCity) || docAddress.includes(profileState)) {
      checks.push({ name: "address_consistency", status: "PASS", detail: "Address consistent with profile location" });
    } else {
      checks.push({
        name: "address_consistency",
        status: "WARNING",
        detail: `Address '${fields.address}' differs from registered city (${targetCitizen?.city})`,
      });
      warnings.push(`Address on document differs from your currently registered city (${targetCitizen?.city}).`);
    }
  } else {
    checks.push({ name: "address_consistency", status: "SKIPPED", detail: "No address specified on document" });
  }

  // Check 6: Validity Period (Expiry Check)
  if (fields.validUntil) {
    try {
      const parts = fields.validUntil.split("-");
      let validDate;
      if (parts[0].length === 4) {
        validDate = new Date(fields.validUntil);
      } else {
        validDate = new Date(`${parts[2]}-${parts[1]}-${parts[0]}`);
      }

      const now = new Date();
      if (isNaN(validDate.getTime())) {
        checks.push({ name: "validity_period", status: "WARNING", detail: "Could not parse expiration date format" });
      } else if (validDate < now) {
        checks.push({
          name: "validity_period",
          status: "FAIL",
          detail: `Document expired on ${fields.validUntil}`,
        });
        errors.push(`The submitted document expired on ${fields.validUntil}.`);
      } else {
        checks.push({ name: "validity_period", status: "PASS", detail: `Document is valid until ${fields.validUntil}` });
      }
    } catch {
      checks.push({ name: "validity_period", status: "SKIPPED", detail: "Validity evaluation skipped" });
    }
  } else {
    checks.push({ name: "validity_period", status: "SKIPPED", detail: "No expiration date specified" });
  }

  // Determine overall status and processing confidence
  const hasFailures = checks.some((c) => c.status === "FAIL");
  const hasWarnings = checks.some((c) => c.status === "WARNING");

  let status = "VALID";
  let confidence = classificationConfidence;

  if (hasFailures) {
    status = "INVALID";
    confidence = Math.max(0.4, confidence - 0.2);
  } else if (hasWarnings) {
    status = "REVIEW_REQUIRED";
    confidence = Math.min(0.9, confidence);
  } else {
    status = "VALID";
    confidence = Math.min(0.98, Math.max(0.92, confidence));
  }

  return {
    status,
    confidence: Math.round(confidence * 100) / 100,
    simulated: true,
    checks,
    errors,
    warnings,
  };
}
