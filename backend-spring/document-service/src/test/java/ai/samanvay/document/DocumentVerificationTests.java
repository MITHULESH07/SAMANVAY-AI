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
    void validAadhaarPanAndVoterIdPresetsPass() {
        for (String key : new String[]{"AADHAAR_CARD_VALID", "PAN_CARD_VALID", "VOTER_ID_VALID"}) {
            byte[] bytes = SyntheticFixtures.SYNTHETIC_TEMPLATES.get(key).getBytes(StandardCharsets.UTF_8);
            MockMultipartFile file = new MockMultipartFile("document", key.toLowerCase() + ".txt", "text/plain", bytes);
            Map<String, Object> result = verificationService.verifyDocument(file, null, "REQ-TEST-" + key, CitizenProfile.defaultDemoCitizen());
            assertEquals("IDENTITY_DOCUMENT", result.get("documentType"), "Expected IDENTITY_DOCUMENT for " + key);
            assertEquals("VALID", result.get("status"), "Expected VALID for " + key + ", errors=" + result.get("errors"));
        }
    }

    @Test
    void expiredVoterIdFailsValidity() {
        byte[] bytes = SyntheticFixtures.SYNTHETIC_TEMPLATES.get("VOTER_ID_EXPIRED_PROOF").getBytes(StandardCharsets.UTF_8);
        MockMultipartFile file = new MockMultipartFile("document", "voter_id_expired.txt", "text/plain", bytes);
        Map<String, Object> result = verificationService.verifyDocument(file, null, "REQ-TEST-EXP", CitizenProfile.defaultDemoCitizen());
        assertEquals("INVALID", result.get("status"));
    }

    @Test
    void unknownDocumentFails() {
        byte[] bytes = SyntheticFixtures.SYNTHETIC_TEMPLATES.get("UNKNOWN_DOCUMENT").getBytes(StandardCharsets.UTF_8);
        MockMultipartFile file = new MockMultipartFile("document", "grocery.txt", "text/plain", bytes);
        Map<String, Object> result = verificationService.verifyDocument(file, null, "REQ-TEST-3", CitizenProfile.defaultDemoCitizen());
        assertEquals("INVALID", result.get("status"));
        assertEquals("UNKNOWN", result.get("documentType"));
    }
}
