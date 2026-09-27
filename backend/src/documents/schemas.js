// Zod Schemas for Supported Document Types and Machine-Readable Verification Result Contract in Samanvay AI
import { z } from "zod";

export const DOCUMENT_TYPES = {
  INCOME_CERTIFICATE: "INCOME_CERTIFICATE",
  ADDRESS_PROOF: "ADDRESS_PROOF",
  COMMUNITY_CERTIFICATE: "COMMUNITY_CERTIFICATE",
  IDENTITY_DOCUMENT: "IDENTITY_DOCUMENT",
  RESIDENCE_CERTIFICATE: "RESIDENCE_CERTIFICATE",
  UNKNOWN: "UNKNOWN",
};

export const CHECK_STATUSES = ["PASS", "FAIL", "WARNING", "SKIPPED"];

export const incomeCertificateSchema = z.object({
  certificateNumber: z.string().min(3, "Certificate Number is required"),
  name: z.string().min(2, "Citizen Name is required"),
  citizenId: z.string().min(3, "Citizen ID is required"),
  address: z.string().min(3, "Address is required"),
  annualIncome: z.number().positive("Annual income must be a positive number"),
  issueDate: z.string().min(8, "Issue date is required"),
  validUntil: z.string().min(8, "Validity expiration date is required"),
});

export const addressProofSchema = z.object({
  consumerName: z.string().min(2, "Consumer Name is required"),
  citizenId: z.string().min(3, "Citizen ID is required"),
  address: z.string().min(3, "Address is required"),
  billDate: z.string().min(8, "Bill date is required"),
  validUntil: z.string().min(8, "Validity expiration date is required"),
});

export const communityCertificateSchema = z.object({
  certificateNumber: z.string().min(3, "Certificate Number is required"),
  name: z.string().min(2, "Applicant Name is required"),
  citizenId: z.string().min(3, "Citizen ID is required"),
  address: z.string().min(3, "Address is required"),
  category: z.string().min(2, "Community/Category is required"),
  issueDate: z.string().min(8, "Issue date is required"),
  validUntil: z.string().min(8, "Validity date is required"),
});

export const identityDocumentSchema = z.object({
  identityNumber: z.string().min(3, "Identity Number is required"),
  name: z.string().min(2, "Full Name is required"),
  citizenId: z.string().min(3, "Citizen ID is required"),
  dob: z.string().optional(),
  gender: z.string().optional(),
  address: z.string().min(3, "Address is required"),
});

export const residenceCertificateSchema = z.object({
  certificateNumber: z.string().min(3, "Certificate Number is required"),
  name: z.string().min(2, "Resident Name is required"),
  citizenId: z.string().min(3, "Citizen ID is required"),
  city: z.string().min(2, "City is required"),
  state: z.string().min(2, "State is required"),
  issueDate: z.string().min(8, "Issue date is required"),
  validUntil: z.string().min(8, "Validity date is required"),
});

export const SCHEMAS_BY_TYPE = {
  [DOCUMENT_TYPES.INCOME_CERTIFICATE]: incomeCertificateSchema,
  [DOCUMENT_TYPES.ADDRESS_PROOF]: addressProofSchema,
  [DOCUMENT_TYPES.COMMUNITY_CERTIFICATE]: communityCertificateSchema,
  [DOCUMENT_TYPES.IDENTITY_DOCUMENT]: identityDocumentSchema,
  [DOCUMENT_TYPES.RESIDENCE_CERTIFICATE]: residenceCertificateSchema,
};

export function validateDocumentSchema(documentType, fields) {
  const schema = SCHEMAS_BY_TYPE[documentType];
  if (!schema) {
    return {
      valid: false,
      errors: [`No validation schema found for document type: ${documentType}`],
    };
  }

  const result = schema.safeParse(fields);
  if (!result.success) {
    const issues = result.error.issues || result.error.errors || [];
    const formattedErrors = issues.map((e) => `${e.path?.join(".") || "field"}: ${e.message}`);
    return {
      valid: false,
      errors: formattedErrors,
    };
  }

  return {
    valid: true,
    data: result.data,
    errors: [],
  };
}

// Canonical Machine-Readable Verification Result Contract Schema
export const verificationResultSchema = z.object({
  verificationId: z.string().min(1, "verificationId is required"),
  requestId: z.string().min(1, "requestId is required"),

  document: z.object({
    fileName: z.string().min(1, "fileName is required"),
    mimeType: z.string().min(1, "mimeType is required"),
    documentType: z.string().min(1, "documentType is required"),
  }),

  status: z.enum(["VALID", "INVALID", "REVIEW_REQUIRED"]),

  simulated: z.boolean(),

  processingConfidence: z.number().min(0).max(1),

  checks: z.object({
    fileValidity: z.enum(["PASS", "FAIL", "WARNING", "SKIPPED"]),
    documentType: z.enum(["PASS", "FAIL", "WARNING", "SKIPPED"]),
    requiredFields: z.enum(["PASS", "FAIL", "WARNING", "SKIPPED"]),
    fieldFormats: z.enum(["PASS", "FAIL", "WARNING", "SKIPPED"]),
    citizenIdMatch: z.enum(["PASS", "FAIL", "WARNING", "SKIPPED"]),
    nameMatch: z.enum(["PASS", "FAIL", "WARNING", "SKIPPED"]),
    addressConsistency: z.enum(["PASS", "FAIL", "WARNING", "SKIPPED"]),
    validityPeriod: z.enum(["PASS", "FAIL", "WARNING", "SKIPPED"]),
  }),

  fields: z.record(z.any()),

  errors: z.array(z.string()),

  warnings: z.array(z.string()),

  metadata: z.object({
    parser: z.string(),
    classifier: z.string(),
    verificationEngine: z.string(),
    verifiedAt: z.string(),
  }),
});
