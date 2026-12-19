package ai.samanvay.rag;

import ai.samanvay.rag.service.PdfStorageAndIngestService;
import ai.samanvay.rag.service.RagSearchService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class RagSearchTests {

    @Autowired
    private RagSearchService ragService;

    @Autowired
    private PdfStorageAndIngestService pdfIngestService;

    @Test
    void searchesLocalKnowledgeBaseWithCitations() {
        Map<String, Object> res = ragService.searchKnowledge("documents required for income certificate", Map.of());
        assertEquals("LocalKnowledge", res.get("provider"));
        assertNotNull(res.get("answer"));
        assertTrue(((Number) res.get("retrievedChunks")).intValue() > 0);
        assertEquals(true, res.get("grounded"));
    }

    @Test
    void storesIndexesSearchesAndDeletesUploadedPdf() throws IOException {
        byte[] pdfBytes = createTestPdf("Solar Rooftop Subsidy Guideline 2026: Citizens receive 40 percent rebate.");
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "solar-subsidy-2026.pdf",
                "application/pdf",
                pdfBytes
        );

        Map<String, Object> ingested = pdfIngestService.ingestPdf(
                file,
                "Solar Rooftop Subsidy 2026",
                "welfare_scheme",
                "Energy Department"
        );
        String docId = (String) ingested.get("id");
        assertNotNull(docId);
        assertEquals("INDEXED", ingested.get("status"));
        assertEquals(1, ingested.get("pageCount"));
        assertTrue(((Number) ingested.get("chunkCount")).intValue() >= 1);

        try {
            Optional<Path> storedPath = pdfIngestService.getStoredPdfPath(docId);
            assertTrue(storedPath.isPresent());
            assertTrue(Files.exists(storedPath.get()));

            Map<String, Object> search = ragService.searchKnowledge("solar rooftop subsidy rebate", Map.of("limit", 3));
            assertEquals(true, search.get("grounded"));
            String answer = String.valueOf(search.get("answer")).toLowerCase();
            assertTrue(answer.contains("solar") || answer.contains("subsidy"),
                    "Expected uploaded PDF content in RAG answer, got: " + answer);
        } finally {
            assertTrue(pdfIngestService.deleteDocument(docId));
            assertTrue(pdfIngestService.getStoredPdfPath(docId).isEmpty());
        }
    }

    private byte[] createTestPdf(String text) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText(text);
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
