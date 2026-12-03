package com.cslm.service;

import com.cslm.domain.AuditLog;
import com.cslm.dto.AuditLogDtos.AuditLogResponse;
import com.cslm.repository.AuditLogRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuditLogServiceTest {

    private final AuditLogRepository auditLogRepository = mock(AuditLogRepository.class);
    private final AuditLogService auditLogService = new AuditLogService(auditLogRepository);

    @Test
    void findAllWithoutFiltersDelegatesToUnfilteredQuery() {
        Pageable pageable = PageRequest.of(0, 20);
        when(auditLogRepository.findAllByOrderByTimestampDesc(pageable))
                .thenReturn(new PageImpl<>(List.of(sampleEntry())));

        Page<AuditLogResponse> result = auditLogService.findAll(null, null, pageable);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).entityName()).isEqualTo("Certificate");
        verify(auditLogRepository, never()).findByEntityNameAndEntityIdOrderByTimestampDesc(any(), any(), any());
    }

    @Test
    void findAllWithBothFiltersDelegatesToFilteredQuery() {
        Pageable pageable = PageRequest.of(0, 20);
        when(auditLogRepository.findByEntityNameAndEntityIdOrderByTimestampDesc("Certificate", "182", pageable))
                .thenReturn(new PageImpl<>(List.of(sampleEntry())));

        Page<AuditLogResponse> result = auditLogService.findAll("Certificate", "182", pageable);

        assertThat(result.getContent()).hasSize(1);
        verify(auditLogRepository, never()).findAllByOrderByTimestampDesc(any());
    }

    @Test
    void findAllWithOnlyOneFilterFallsBackToUnfilteredQuery() {
        // Documents current behavior: the service only applies the entity filter when BOTH
        // entityName and entityId are provided; a partial filter is silently ignored.
        Pageable pageable = PageRequest.of(0, 20);
        when(auditLogRepository.findAllByOrderByTimestampDesc(pageable))
                .thenReturn(new PageImpl<>(List.of(sampleEntry())));

        auditLogService.findAll("Certificate", null, pageable);

        verify(auditLogRepository, never()).findByEntityNameAndEntityIdOrderByTimestampDesc(any(), any(), any());
        verify(auditLogRepository).findAllByOrderByTimestampDesc(pageable);
    }

    @Test
    void mapsAllAuditLogFieldsIntoResponse() {
        Pageable pageable = PageRequest.of(0, 20);
        when(auditLogRepository.findAllByOrderByTimestampDesc(pageable))
                .thenReturn(new PageImpl<>(List.of(sampleEntry())));

        AuditLogResponse response = auditLogService.findAll(null, null, pageable).getContent().get(0);

        assertThat(response.id()).isEqualTo(1L);
        assertThat(response.username()).isEqualTo("jsmith");
        assertThat(response.action()).isEqualTo("UPDATE");
        assertThat(response.entityName()).isEqualTo("Certificate");
        assertThat(response.entityId()).isEqualTo("182");
        assertThat(response.fieldName()).isEqualTo("expirationDate");
        assertThat(response.oldValue()).isEqualTo("2026-10-10");
        assertThat(response.newValue()).isEqualTo("2027-10-10");
    }

    private AuditLog sampleEntry() {
        return AuditLog.builder()
                .id(1L)
                .username("jsmith")
                .action("UPDATE")
                .entityName("Certificate")
                .entityId("182")
                .fieldName("expirationDate")
                .oldValue("2026-10-10")
                .newValue("2027-10-10")
                .timestamp(LocalDateTime.now())
                .build();
    }
}
