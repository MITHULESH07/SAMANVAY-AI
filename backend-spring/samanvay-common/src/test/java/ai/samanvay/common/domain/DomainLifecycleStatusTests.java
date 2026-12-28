package ai.samanvay.common.domain;

import ai.samanvay.common.domain.DomainStatuses.ApplicationStatus;
import ai.samanvay.common.domain.DomainStatuses.OperationStatus;
import ai.samanvay.common.domain.DomainStatuses.RequestStatus;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DomainLifecycleStatusTests {

    @Test
    void parentRequestStatusAggregationForIndependentServices() {
        assertEquals(RequestStatus.CREATED, DomainStatuses.aggregateParentStatus(List.of(
                OperationStatus.CREATED, OperationStatus.CREATED, OperationStatus.CREATED)));

        // Classic Module 2 example: Aadhaar APPROVED, PAN UNDER_VERIFICATION, Voter ID ADDITIONAL_INFO_REQUIRED
        assertEquals(RequestStatus.PARTIALLY_COMPLETED, DomainStatuses.aggregateParentStatus(List.of(
                OperationStatus.APPROVED, OperationStatus.UNDER_VERIFICATION, OperationStatus.ADDITIONAL_INFO_REQUIRED)));

        assertEquals(RequestStatus.COMPLETED, DomainStatuses.aggregateParentStatus(List.of(
                OperationStatus.APPROVED, OperationStatus.APPROVED, OperationStatus.APPROVED)));

        assertEquals(RequestStatus.IN_PROGRESS, DomainStatuses.aggregateParentStatus(List.of(
                OperationStatus.SUBMISSION_RECORDED, OperationStatus.UNDER_VERIFICATION, OperationStatus.READY_FOR_SUBMISSION)));

        assertEquals(RequestStatus.FAILED, DomainStatuses.aggregateParentStatus(List.of(
                OperationStatus.FAILED, OperationStatus.REJECTED)));

        assertEquals(RequestStatus.CANCELLED, DomainStatuses.aggregateParentStatus(List.of(
                OperationStatus.CANCELLED, OperationStatus.CANCELLED)));
    }

    @Test
    void invalidApplicationStatusTransitionsAreRejected() {
        assertFalse(DomainStatuses.isValidTransition(ApplicationStatus.APPROVED, ApplicationStatus.DRAFT));
        assertFalse(DomainStatuses.isValidTransition(ApplicationStatus.REJECTED, ApplicationStatus.SUBMITTED));
        assertFalse(DomainStatuses.isValidTransition(ApplicationStatus.CANCELLED, ApplicationStatus.APPROVED));
        assertFalse(DomainStatuses.isValidTransition(ApplicationStatus.DRAFT, ApplicationStatus.APPROVED));
        assertFalse(DomainStatuses.isValidTransition(ApplicationStatus.FAILED, ApplicationStatus.UNDER_VERIFICATION));
    }

    @Test
    void validApplicationLifecycleTransitionsAreAllowed() {
        assertTrue(DomainStatuses.isValidTransition(ApplicationStatus.DRAFT, ApplicationStatus.READY_FOR_SUBMISSION));
        assertTrue(DomainStatuses.isValidTransition(ApplicationStatus.READY_FOR_SUBMISSION, ApplicationStatus.SUBMITTED));
        assertTrue(DomainStatuses.isValidTransition(ApplicationStatus.SUBMITTED, ApplicationStatus.UNDER_VERIFICATION));
        assertTrue(DomainStatuses.isValidTransition(ApplicationStatus.UNDER_VERIFICATION, ApplicationStatus.ADDITIONAL_INFO_REQUIRED));
        assertTrue(DomainStatuses.isValidTransition(ApplicationStatus.ADDITIONAL_INFO_REQUIRED, ApplicationStatus.UNDER_VERIFICATION));
        assertTrue(DomainStatuses.isValidTransition(ApplicationStatus.UNDER_VERIFICATION, ApplicationStatus.APPROVED));
        assertTrue(DomainStatuses.isValidTransition(ApplicationStatus.UNDER_VERIFICATION, ApplicationStatus.REJECTED));
    }
}
