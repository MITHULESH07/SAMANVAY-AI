package ai.samanvay.document;

import ai.samanvay.common.model.CitizenProfile;
import ai.samanvay.document.data.SyntheticFixtures;
import ai.samanvay.document.service.DocumentVerificationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class DocumentVerificationTests {

    @Autowired
    private DocumentVerificationService verificationService;

    @Test
    void validIncomeCertificatePasses() {
        MockMultipartFile file = new MockMultipartFile(
                "document", "income.txt", "text/plain",
                SyntheticFixtures.SYNTHETIC_TEMPLATES.get("INCOME_CERTIFICATE_VALID").getBytes(StandardCharsets.UTF_8));
        Map<String, Object> res = verificationService.verifyDocument(file, null, "REQ-TEST-1", CitizenProfile.defaultDemoCitizen());
        assertEquals(true, res.get("success"));
        assertEquals("VALID", res.get("status"));
        assertEquals("INCOME_CERTIFICATE", res.get("documentType"));
    }

    @Test
    void expiredIncomeCertificateFails() {
        MockMultipartFile file = new MockMultipartFile(
                "document", "expired.txt", "text/plain",
                SyntheticFixtures.SYNTHETIC_TEMPLATES.get("INCOME_CERTIFICATE_EXPIRED").getBytes(StandardCharsets.UTF_8));
        Map<String, Object> res = verificationService.verifyDocument(file, null, "REQ-TEST-2", CitizenProfile.defaultDemoCitizen());
        assertEquals(false, res.get("success"));
        assertEquals("INVALID", res.get("status"));
    }

    @Test
    void unknownDocumentFails() {
        MockMultipartFile file = new MockMultipartFile(
                "document", "grocery.txt", "text/plain",
                SyntheticFixtures.SYNTHETIC_TEMPLATES.get("UNKNOWN_DOCUMENT").getBytes(StandardCharsets.UTF_8));
        Map<String, Object> res = verificationService.verifyDocument(file, null, "REQ-TEST-3", CitizenProfile.defaultDemoCitizen());
        assertEquals(false, res.get("success"));
        assertEquals("UNKNOWN", res.get("documentType"));
    }
}
