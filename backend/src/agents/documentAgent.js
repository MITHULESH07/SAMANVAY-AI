// Document Agent — handles required document checklists + document processing and canonical verification workflow.
import { executeTool } from "../mcp/registry.js";
import { parseDocument } from "../documents/documentProcessor.js";
import { classifyDocument } from "../documents/documentClassifier.js";
import { extractFields } from "../documents/fieldExtractor.js";
import { runVerificationEngine } from "../documents/verificationEngine.js";
import { buildVerificationResult } from "../documents/verificationResult.js";
import { eventBus } from "../events/eventBus.js";
import { genRequestId } from "../utils/ids.js";
import { citizen as defaultCitizen } from "../data/mockData.js";

export const documentAgent = {
  name: "Document Agent",
  key: "document",

  async getRequiredDocuments({ service, _context }) {
    const start = Date.now();
    const toolResult = await executeTool("get_required_documents", {
      service,
      _context: { ..._context, agent: this.name },
    });
    return {
      success: toolResult.success,
      agent: this.name,
      durationMs: Date.now() - start,
      toolResult,
      error: toolResult.error || null,
    };
  },

  async verifyDocument({ file, documentTypeHint, requestId: inputReqId, citizenProfile = defaultCitizen }) {
    const requestId = inputReqId || genRequestId();
    const verificationId = `VER-${new Date().getFullYear()}-${Math.floor(10000 + Math.random() * 90000)}`;
    const start = Date.now();

    // Event 1: Upload started & completed
    eventBus.emitEvent(requestId, {
      type: "document_upload_started",
      agent: this.name,
      fileName: file?.originalname || "unknown",
      size: file?.size || 0,
      timestamp: new Date().toISOString(),
    });

    eventBus.emitEvent(requestId, {
      type: "document_upload_completed",
      agent: this.name,
      fileName: file?.originalname || "unknown",
      size: file?.size || 0,
      timestamp: new Date().toISOString(),
    });

    // Event 2: Processing started
    eventBus.emitEvent(requestId, {
      type: "document_processing_started",
      agent: this.name,
      fileName: file?.originalname || "unknown",
      timestamp: new Date().toISOString(),
    });

    // Step 1: Parse Document
    const parseResult = await parseDocument(file);
    if (!parseResult.success) {
      const errorMsg = parseResult.error?.message || "Document parsing failed";

      const canonicalResult = buildVerificationResult({
        verificationId,
        requestId,
        file,
        documentType: "UNKNOWN",
        fields: {},
        verification: {
          status: "INVALID",
          confidence: 0,
          errors: [errorMsg],
          warnings: [],
          checks: [{ name: "file_validity", status: "FAIL" }],
        },
        metadata: {
          parser: "error",
          classifier: "none",
          verificationEngine: "rule-based",
          verifiedAt: new Date().toISOString(),
        },
      });

      // Compact SSE event
      eventBus.emitEvent(requestId, {
        type: "document_verification_failed",
        requestId,
        data: {
          verificationId,
          documentType: canonicalResult.document.documentType,
          status: canonicalResult.status,
          processingConfidence: canonicalResult.processingConfidence,
        },
        error: errorMsg,
        code: parseResult.error?.code || "DOCUMENT_PARSE_FAILED",
        timestamp: new Date().toISOString(),
      });

      return {
        success: false,
        verificationResult: canonicalResult,
        // Top-level backwards compatibility fields
        requestId: canonicalResult.requestId,
        verificationId: canonicalResult.verificationId,
        status: canonicalResult.status,
        documentType: canonicalResult.document.documentType,
        simulated: canonicalResult.simulated,
        confidence: canonicalResult.processingConfidence,
        processingConfidence: canonicalResult.processingConfidence,
        fields: canonicalResult.fields,
        checks: canonicalResult.checks,
        errors: canonicalResult.errors,
        warnings: canonicalResult.warnings,
        metadata: canonicalResult.metadata,
        durationMs: Date.now() - start,
      };
    }

    eventBus.emitEvent(requestId, {
      type: "document_processing_completed",
      agent: this.name,
      pageCount: parseResult.metadata.pageCount,
      timestamp: new Date().toISOString(),
    });

    // Event 3: Document Classification
    eventBus.emitEvent(requestId, {
      type: "document_classification_started",
      agent: this.name,
      timestamp: new Date().toISOString(),
    });

    const classification = classifyDocument(parseResult.text, parseResult.metadata);
    const documentType = documentTypeHint || classification.documentType;

    eventBus.emitEvent(requestId, {
      type: "document_classification_completed",
      agent: this.name,
      documentType,
      confidence: classification.confidence,
      reason: classification.reason,
      timestamp: new Date().toISOString(),
    });

    // Event 4: Field Extraction
    eventBus.emitEvent(requestId, {
      type: "document_extraction_started",
      agent: this.name,
      documentType,
      timestamp: new Date().toISOString(),
    });

    const fields = extractFields(parseResult.text, documentType);

    eventBus.emitEvent(requestId, {
      type: "document_extraction_completed",
      agent: this.name,
      documentType,
      extractedCount: Object.keys(fields).length,
      fields,
      timestamp: new Date().toISOString(),
    });

    // Event 5: Schema Validation & Verification Checks
    eventBus.emitEvent(requestId, {
      type: "document_validation_started",
      agent: this.name,
      documentType,
      timestamp: new Date().toISOString(),
    });

    eventBus.emitEvent(requestId, {
      type: "document_verification_started",
      agent: this.name,
      verificationId,
      documentType,
      timestamp: new Date().toISOString(),
    });

    const engineResult = runVerificationEngine({
      documentType,
      fields,
      targetCitizen: citizenProfile,
      classificationConfidence: classification.confidence,
    });

    eventBus.emitEvent(requestId, {
      type: "document_validation_completed",
      agent: this.name,
      checksCount: engineResult.checks.length,
      errorsCount: engineResult.errors.length,
      timestamp: new Date().toISOString(),
    });

    // Build & validate canonical verificationResult contract
    const canonicalResult = buildVerificationResult({
      verificationId,
      requestId,
      file,
      documentType,
      fields,
      verification: engineResult,
      metadata: {
        ...parseResult.metadata,
        classifier: "deterministic",
        verificationEngine: "rule-based",
        verifiedAt: new Date().toISOString(),
      },
    });

    // Compact SSE completion/failure event (avoid sensitive document leak in event bus)
    const finalEvent = {
      type: canonicalResult.status === "INVALID" ? "document_verification_failed" : "document_verification_completed",
      requestId,
      data: {
        verificationId: canonicalResult.verificationId,
        documentType: canonicalResult.document.documentType,
        status: canonicalResult.status,
        processingConfidence: canonicalResult.processingConfidence,
      },
      // Keep summary status and error notes
      status: canonicalResult.status,
      confidence: canonicalResult.processingConfidence,
      processingConfidence: canonicalResult.processingConfidence,
      documentType: canonicalResult.document.documentType,
      errors: canonicalResult.errors,
      warnings: canonicalResult.warnings,
      durationMs: Date.now() - start,
      timestamp: new Date().toISOString(),
    };

    eventBus.emitEvent(requestId, finalEvent);

    return {
      success: true,
      verificationResult: canonicalResult,
      // Backward compatibility fields
      requestId: canonicalResult.requestId,
      verificationId: canonicalResult.verificationId,
      status: canonicalResult.status,
      documentType: canonicalResult.document.documentType,
      simulated: canonicalResult.simulated,
      confidence: canonicalResult.processingConfidence,
      processingConfidence: canonicalResult.processingConfidence,
      fields: canonicalResult.fields,
      checks: canonicalResult.checks,
      errors: canonicalResult.errors,
      warnings: canonicalResult.warnings,
      metadata: canonicalResult.metadata,
      durationMs: Date.now() - start,
      timestamp: new Date().toISOString(),
    };
  },
};
