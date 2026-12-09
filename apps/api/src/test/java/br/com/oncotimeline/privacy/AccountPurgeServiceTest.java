package br.com.oncotimeline.privacy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.com.oncotimeline.alerts.LabAlertRepository;
import br.com.oncotimeline.audit.AuditService;
import br.com.oncotimeline.documents.Document;
import br.com.oncotimeline.documents.DocumentRepository;
import br.com.oncotimeline.documents.DocumentStorage;
import br.com.oncotimeline.documents.LabResultRepository;
import br.com.oncotimeline.domain.AuditLogRepository;
import br.com.oncotimeline.domain.ConsentRecordRepository;
import br.com.oncotimeline.domain.InviteTokenRepository;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.User;
import br.com.oncotimeline.domain.UserRepository;
import br.com.oncotimeline.reports.TimelineReportRepository;
import br.com.oncotimeline.timeline.ManualEventRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

@ExtendWith(MockitoExtension.class)
class AccountPurgeServiceTest {

  @Mock private PatientRepository patientRepository;
  @Mock private UserRepository userRepository;
  @Mock private ConsentRecordRepository consentRecordRepository;
  @Mock private InviteTokenRepository inviteTokenRepository;
  @Mock private DocumentRepository documentRepository;
  @Mock private LabResultRepository labResultRepository;
  @Mock private ManualEventRepository manualEventRepository;
  @Mock private LabAlertRepository labAlertRepository;
  @Mock private TimelineReportRepository reportRepository;
  @Mock private DocumentStorage documentStorage;
  @Mock private AuditLogRepository auditLogRepository;
  @Mock private AuditService auditService;
  @Mock private PlatformTransactionManager transactionManager;

  private AccountPurgeService service;
  private Patient patient;

  @BeforeEach
  void setup() {
    lenient().when(transactionManager.getTransaction(any(TransactionDefinition.class)))
        .thenReturn(new SimpleTransactionStatus());
    service = new AccountPurgeService(
        patientRepository, userRepository, consentRecordRepository,
        inviteTokenRepository, documentRepository, labResultRepository,
        manualEventRepository, labAlertRepository, reportRepository,
        documentStorage, auditLogRepository, auditService, transactionManager);
    patient = new Patient();
    patient.setId(UUID.randomUUID());
    User user = new User();
    user.setId(UUID.randomUUID());
    patient.setUser(user);
  }

  @Test
  void purgeDeletesObjectsBeforeRowsAndAuditsCountsOnly() {
    Instant now = Instant.parse("2027-01-01T00:00:00Z");
    Document document = new Document();
    document.setId(UUID.randomUUID());
    document.setStorageKey("documents/secret/original.pdf");
    when(patientRepository.claimPurge(eq(patient.getId()), eq(now), any())).thenReturn(1);
    when(documentRepository.countByPatientId(patient.getId())).thenReturn(1L);
    when(documentRepository.findByPatientIdOrderByCreatedAtAscIdAsc(eq(patient.getId()), any()))
        .thenReturn(List.of(document));
    when(patientRepository.findById(patient.getId())).thenReturn(Optional.of(patient));
    when(manualEventRepository.countByPatientId(patient.getId())).thenReturn(2L);
    when(labResultRepository.countByPatientId(patient.getId())).thenReturn(3L);
    when(auditLogRepository.findIdsByPatientId(patient.getId())).thenReturn(List.of(7L, 8L));

    assertTrue(service.purgeOne(patient.getId(), now));

    InOrder order = inOrder(
        documentStorage, labAlertRepository, reportRepository, labResultRepository,
        documentRepository, manualEventRepository, consentRecordRepository,
        inviteTokenRepository, patientRepository, userRepository);
    order.verify(documentStorage).deleteAllVersions(document.getStorageKey());
    order.verify(labAlertRepository).deleteByPatientId(patient.getId());
    order.verify(reportRepository).deleteByPatientId(patient.getId());
    order.verify(labResultRepository).deleteByPatientId(patient.getId());
    order.verify(documentRepository).deleteByPatientId(patient.getId());
    order.verify(manualEventRepository).deleteByPatientId(patient.getId());
    order.verify(consentRecordRepository).deleteByPatientId(patient.getId());
    order.verify(inviteTokenRepository).deleteByPatientId(patient.getId());
    order.verify(patientRepository).delete(patient);
    verify(auditLogRepository).anonymizeByIds(List.of(7L, 8L)); // M14
    order.verify(userRepository).deleteById(patient.getUser().getId());

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> metadata = ArgumentCaptor.forClass(Map.class);
    verify(auditService).registrar(any(), eq(null), eq("account.purged"),
        eq("account"), eq(null), eq(null), metadata.capture(), any());
    assertEquals(1L, metadata.getValue().get("documentCount"));
    assertFalse(metadata.getValue().toString().contains(patient.getId().toString()));
  }

  @Test
  void unclaimedPurgeDoesNothing() {
    Instant now = Instant.now();
    when(patientRepository.claimPurge(eq(patient.getId()), eq(now), any())).thenReturn(0);

    assertFalse(service.purgeOne(patient.getId(), now));

    verify(documentStorage, never()).deleteAllVersions(any());
    verify(patientRepository, never()).delete(any());
  }
}
