// Document Classifier — deterministic document type classification for Samanvay AI
import { DOCUMENT_TYPES } from "./schemas.js";

export function classifyDocument(text = "", metadata = {}) {
  const normalized = (text || "").toUpperCase();

  if (normalized.includes("INCOME CERTIFICATE") || normalized.includes("ANNUAL INCOME") || normalized.includes("INC-2026")) {
    return {
      documentType: DOCUMENT_TYPES.INCOME_CERTIFICATE,
      confidence: 0.98,
      reason: "Matched INCOME CERTIFICATE header and revenue identifiers",
    };
  }

  if (
    normalized.includes("ELECTRICITY") ||
    normalized.includes("UTILITY BILL") ||
    normalized.includes("CONSUMER NUMBER") ||
    normalized.includes("EB-2026") ||
    normalized.includes("RENT AGREEMENT") ||
    normalized.includes("ADDRESS PROOF")
  ) {
    return {
      documentType: DOCUMENT_TYPES.ADDRESS_PROOF,
      confidence: 0.96,
      reason: "Matched utility bill / address proof structure and consumer identifiers",
    };
  }

  if (
    normalized.includes("COMMUNITY AND CASTE") ||
    normalized.includes("COMMUNITY CERTIFICATE") ||
    normalized.includes("COMM-2026") ||
    normalized.includes("SUB-CASTE")
  ) {
    return {
      documentType: DOCUMENT_TYPES.COMMUNITY_CERTIFICATE,
      confidence: 0.97,
      reason: "Matched COMMUNITY CERTIFICATE header and category identifiers",
    };
  }

  if (
    normalized.includes("IDENTITY CARD") ||
    normalized.includes("IDENTITY NUMBER") ||
    normalized.includes("CITIZEN IDENTITY") ||
    normalized.includes("AADHAAR")
  ) {
    return {
      documentType: DOCUMENT_TYPES.IDENTITY_DOCUMENT,
      confidence: 0.95,
      reason: "Matched synthetic identity card structure",
    };
  }

  if (
    normalized.includes("DOMICILE") ||
    normalized.includes("RESIDENCE CERTIFICATE") ||
    normalized.includes("RES-2026") ||
    normalized.includes("YEARS OF RESIDENCE")
  ) {
    return {
      documentType: DOCUMENT_TYPES.RESIDENCE_CERTIFICATE,
      confidence: 0.97,
      reason: "Matched DOMICILE & RESIDENCE CERTIFICATE structure",
    };
  }

  return {
    documentType: DOCUMENT_TYPES.UNKNOWN,
    confidence: 0.2,
    reason: "Unrecognized document format or missing government headers",
  };
}
