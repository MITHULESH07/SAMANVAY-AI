import { createRequire } from "module";
const require = createRequire(import.meta.url);
const pdfParse = require("pdf-parse");


export const ALLOWED_MIME_TYPES = [
  "application/pdf",
  "image/png",
  "image/jpeg",
  "image/jpg",
  "text/plain",
];

export const MAX_FILE_SIZE_BYTES = 10 * 1024 * 1024; // 10MB

export async function parseDocument(file) {
  if (!file) {
    return {
      success: false,
      error: { code: "EMPTY_FILE", message: "No document file provided" },
    };
  }

  const { originalname, mimetype, size, buffer } = file;

  if (size === 0 || !buffer || buffer.length === 0) {
    return {
      success: false,
      error: { code: "EMPTY_FILE", message: "Uploaded file is empty" },
    };
  }

  if (size > MAX_FILE_SIZE_BYTES) {
    return {
      success: false,
      error: {
        code: "FILE_TOO_LARGE",
        message: `File size exceeds 10MB limit (size: ${(size / (1024 * 1024)).toFixed(2)}MB)`,
      },
    };
  }

  const normalizedMime = (mimetype || "").toLowerCase();
  const ext = (originalname || "").split(".").pop().toLowerCase();

  const isAllowed =
    ALLOWED_MIME_TYPES.includes(normalizedMime) ||
    ["pdf", "png", "jpg", "jpeg", "txt"].includes(ext);

  if (!isAllowed) {
    return {
      success: false,
      error: {
        code: "UNSUPPORTED_FILE_TYPE",
        message: `File type '${mimetype || ext}' is not supported. Supported types: PDF, PNG, JPG, JPEG, TXT`,
      },
    };
  }

  try {
    let extractedText = "";
    let pageCount = 1;

    if (normalizedMime === "application/pdf" || ext === "pdf") {
      try {
        const data = await pdfParse(buffer);
        extractedText = data.text || "";
        pageCount = data.numpages || 1;
      } catch (pdfErr) {
        // Fallback: Check if buffer contains plain text (e.g. simulated text in demo)
        const utfText = buffer.toString("utf8");
        if (utfText.includes("CERTIFICATE") || utfText.includes("Citizen ID")) {
          extractedText = utfText;
        } else {
          return {
            success: false,
            error: {
              code: "DOCUMENT_PARSE_FAILED",
              message: "Failed to parse PDF content. Document may be corrupt or encrypted.",
            },
          };
        }
      }
    } else if (normalizedMime.startsWith("image/") || ["png", "jpg", "jpeg"].includes(ext)) {
      // In this prototype, image OCR simulation or OCR fallback
      // Check if text header is embedded or simulate clean OCR extraction
      const utfText = buffer.toString("utf8");
      if (utfText.includes("CERTIFICATE") || utfText.includes("Citizen ID")) {
        extractedText = utfText;
      } else {
        // OCR layer abstraction: For images without raw demo payload, return PARSER_UNAVAILABLE or clean simulated OCR note
        extractedText = "";
        return {
          success: false,
          error: {
            code: "PARSER_UNAVAILABLE",
            message: "OCR processing engine is currently in simulated mode for raw binary image files. Please provide PDF or text document fixture.",
          },
        };
      }
    } else {
      // Text / Demo format
      extractedText = buffer.toString("utf8");
    }

    if (!extractedText || extractedText.trim().length === 0) {
      return {
        success: false,
        error: {
          code: "DOCUMENT_PARSE_FAILED",
          message: "Document does not contain readable text.",
        },
      };
    }

    return {
      success: true,
      text: extractedText,
      metadata: {
        fileName: originalname,
        mimeType: mimetype || `application/${ext}`,
        sizeBytes: size,
        pageCount,
        parsedAt: new Date().toISOString(),
      },
    };
  } catch (err) {
    return {
      success: false,
      error: {
        code: "DOCUMENT_PARSE_FAILED",
        message: `Document processing failed: ${err?.message || "Unknown error"}`,
      },
    };
  }
}
