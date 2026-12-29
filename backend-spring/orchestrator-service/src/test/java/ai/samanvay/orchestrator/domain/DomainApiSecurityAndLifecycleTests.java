package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.DomainDtos.*;
import ai.samanvay.common.domain.DomainStatuses.ApplicationStatus;
import ai.samanvay.orchestrator.auth.CitizenJwtFilter;
import ai.samanvay.orchestrator.auth.CitizenJwtService;
import ai.samanvay.orchestrator.auth.SecurityConfig;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Verifies Module 2 REST endpoints under the REAL Module 1 Spring Security filter chain.
 */
@WebMvcTest(controllers = DomainApiController.class)
@Import({SecurityConfig.class, CitizenJwtFilter.class, CitizenJwtService.class})
@TestPropertySource(properties = {
        "samanvay.jwt.secret=test-domain-api-jwt-secret-key-at-least-32-bytes-long!",
        "samanvay.jwt.issuer=samanvay-ai",
        "samanvay.jwt.access-ttl-seconds=900",
        "samanvay.internal.token=test-internal-service-token-domain"
})
class DomainApiSecurityAndLifecycleTests {

    @Autowired private MockMvc mockMvc;
    @Autowired private CitizenJwtService jwtService;

    @MockitoBean private DomainDataRepository repo;
    @MockitoBean private DomainLifecycleService lifecycle;
    @MockitoBean private OperatorAssignmentRepository assignRepo;
    @MockitoBean private OperatorTransactionalService txService;
    @MockitoBean private SamanvayDatabaseService db;

    private String citizenAToken;
    private String citizenBToken;
    private String operatorToken;
    private String adminToken;

    @BeforeEach
    void setup() {
        citizenAToken = jwtService.generateAccessToken("CIT-A", "a@example.com", "Citizen A", Set.of("CITIZEN"));
        citizenBToken = jwtService.generateAccessToken("CIT-B", "b@example.com", "Citizen B", Set.of("CITIZEN"));
        operatorToken = jwtService.generateAccessToken("OPR-1", "op@example.com", "Operator One", Set.of("OPERATOR"));
        adminToken = jwtService.generateAccessToken("ADM-1", "admin@example.com", "Admin One", Set.of("ADMIN"));
    }

    @Test
    void anonymousCannotAccessModule2Endpoints() throws Exception {
        mockMvc.perform(get("/api/citizen/profile")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/requests")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/applications")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/documents")).andExpect(status().isUnauthorized());
    }

    @Test
    void citizenCannotSpoofUserIdOnProfileUpdate() throws Exception {
        mockMvc.perform(put("/api/citizen/profile")
                        .header("Authorization", "Bearer " + citizenAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"CIT-B\",\"fullName\":\"Spoofed\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void citizenACannotAccessCitizenBRequestApplicationOrDocument() throws Exception {
        ServiceRequestDto reqB = new ServiceRequestDto(
                "REQ-B", "SR-B", "CIT-B", "ADDRESS_UPDATE", "Move", "WEB", "CREATED", "now", "now", null, 1, List.of());
        ApplicationRecordDto appB = new ApplicationRecordDto(
                "APP-B", "AP-B", "OPR-B", "REQ-B", "CIT-B", "AADHAAR", null, "DRAFT", null, "now", null, "now", "now", 1, List.of());
        DocumentMetadataDto docB = new DocumentMetadataDto(
                "DOC-B", "DM-B", "CIT-B", "ADDRESS_PROOF", "bill.pdf", "application/pdf", 1024, "LOCAL_ENCRYPTED", "abc", "UPLOADED", "UNVERIFIED", "now", "now");

        when(repo.findRequestById("REQ-B", true)).thenReturn(reqB);
        when(repo.findRequestById("REQ-B", false)).thenReturn(reqB);
        when(repo.findApplicationById("APP-B")).thenReturn(appB);
        when(repo.findDocumentById("DOC-B")).thenReturn(docB);

        mockMvc.perform(get("/api/requests/REQ-B").header("Authorization", "Bearer " + citizenAToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/requests/REQ-B/operations").header("Authorization", "Bearer " + citizenAToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/requests/REQ-B/consents").header("Authorization", "Bearer " + citizenAToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/applications/APP-B").header("Authorization", "Bearer " + citizenAToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/applications/APP-B/history").header("Authorization", "Bearer " + citizenAToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/documents/DOC-B").header("Authorization", "Bearer " + citizenAToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void citizenCannotSelfApproveAndAdminCannotFabricateConsent() throws Exception {
        ApplicationRecordDto appA = new ApplicationRecordDto(
                "APP-A", "AP-A", "OPR-A", "REQ-A", "CIT-A", "PAN", null, "UNDER_VERIFICATION", null, "now", null, "now", "now", 1, List.of());
        ServiceRequestDto reqA = new ServiceRequestDto(
                "REQ-A", "SR-A", "CIT-A", "ADDRESS_UPDATE", "Move", "WEB", "IN_PROGRESS", "now", "now", null, 1, List.of());

        when(repo.findApplicationById("APP-A")).thenReturn(appA);
        when(repo.findRequestById("REQ-A", false)).thenReturn(reqA);

        mockMvc.perform(post("/api/applications/APP-A/status")
                        .header("Authorization", "Bearer " + citizenAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/requests/REQ-A/consents")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"consentType\":\"DATA_SHARING\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void invalidStatusTransitionReturnsConflict() throws Exception {
        ApplicationRecordDto approvedApp = new ApplicationRecordDto(
                "APP-1", "AP-1", "OPR-1", "REQ-1", "CIT-A", "AADHAAR", "UID-EXT-1", "APPROVED", "now", "now", "now", "now", "now", 2, List.of());
        when(repo.findApplicationById("APP-1")).thenReturn(approvedApp);
        org.mockito.Mockito.doThrow(new OperatorTransactionalService.InvalidTransitionException("Invalid status transition from APPROVED to DRAFT"))
                .when(txService).executeOperatorTransition(
                        eq("APP-1"), any(), any(), eq(ApplicationStatus.DRAFT), any(), any(), any(), any(), any(), anyBoolean(), anyString(), anyString(), any());

        mockMvc.perform(post("/api/applications/APP-1/status")
                        .header("Authorization", "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DRAFT\",\"remarks\":\"rollback\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_STATUS_TRANSITION"));
    }

    @Test
    void createMultiServiceRequestReturnsCreatedWithIndependentOperations() throws Exception {
        ApplicationRecordDto a1 = new ApplicationRecordDto("APP-1", "AP-AADHAAR-1", "OPR-1", "REQ-1", "CIT-A", "AADHAAR", null, "DRAFT", null, "now", null, "now", "now", 1, List.of());
        ApplicationRecordDto a2 = new ApplicationRecordDto("APP-2", "AP-PAN-2", "OPR-2", "REQ-1", "CIT-A", "PAN", null, "DRAFT", null, "now", null, "now", "now", 1, List.of());
        ApplicationRecordDto a3 = new ApplicationRecordDto("APP-3", "AP-VOTER-3", "OPR-3", "REQ-1", "CIT-A", "VOTER_ID", null, "DRAFT", null, "now", null, "now", "now", 1, List.of());

        ServiceRequestDto created = new ServiceRequestDto(
                "REQ-1", "SR-1001", "CIT-A", "ADDRESS_UPDATE",
                "Update address in Aadhaar, PAN and Voter ID", "CHAT", "CREATED", "now", "now", null, 1,
                List.of(
                        new ServiceOperationDto("OPR-1", "OP-1", "REQ-1", "AADHAAR", "ADDRESS_UPDATE", "CREATED", "{}", null, "now", "now", null, 1, a1),
                        new ServiceOperationDto("OPR-2", "OP-2", "REQ-1", "PAN", "ADDRESS_UPDATE", "CREATED", "{}", null, "now", "now", null, 1, a2),
                        new ServiceOperationDto("OPR-3", "OP-3", "REQ-1", "VOTER_ID", "ADDRESS_UPDATE", "CREATED", "{}", null, "now", "now", null, 1, a3)
                )
        );
        when(lifecycle.createMultiServiceRequest(any(), any())).thenReturn(created);

        mockMvc.perform(post("/api/requests")
                        .header("Authorization", "Bearer " + citizenAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestType": "ADDRESS_UPDATE",
                                  "description": "Update address in Aadhaar, PAN and Voter ID",
                                  "source": "CHAT",
                                  "operations": [
                                    {"serviceCode": "AADHAAR", "operationType": "ADDRESS_UPDATE", "requestedData": {"city": "Bengaluru"}},
                                    {"serviceCode": "PAN", "operationType": "ADDRESS_UPDATE", "requestedData": {"city": "Bengaluru"}},
                                    {"serviceCode": "VOTER_ID", "operationType": "ADDRESS_UPDATE", "requestedData": {"city": "Bengaluru"}}
                                  ]
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.request.overallStatus").value("CREATED"))
                .andExpect(jsonPath("$.request.operations.length()").value(3))
                .andExpect(jsonPath("$.request.operations[0].application.applicationStatus").value("DRAFT"))
                .andExpect(jsonPath("$.request.operations[1].application.applicationStatus").value("DRAFT"))
                .andExpect(jsonPath("$.request.operations[2].application.applicationStatus").value("DRAFT"));
    }
}
