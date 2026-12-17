package ai.samanvay.rag;

import ai.samanvay.rag.service.RagSearchService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class RagSearchTests {

    @Autowired
    private RagSearchService ragService;

    @Test
    void searchesLocalKnowledgeBaseWithCitations() {
        Map<String, Object> res = ragService.searchKnowledge("documents required for income certificate", Map.of());
        assertEquals("LocalKnowledge", res.get("provider"));
        assertNotNull(res.get("answer"));
        assertTrue(((Number) res.get("retrievedChunks")).intValue() > 0);
        assertEquals(true, res.get("grounded"));
    }
}
