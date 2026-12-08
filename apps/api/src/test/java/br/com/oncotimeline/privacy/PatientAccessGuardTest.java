package br.com.oncotimeline.privacy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.domain.ConsentRecordRepository;
import br.com.oncotimeline.domain.Patient;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PatientAccessGuardTest {

  @Mock private ConsentRecordRepository consentRecordRepository;

  @Test
  void revokedAndDeletionRequestedBlockDoctorAndProcessing() {
    PatientAccessGuard guard = new PatientAccessGuard(consentRecordRepository);
    Patient patient = new Patient();
    patient.setId(UUID.randomUUID());
    when(consentRecordRepository.existsByPatientIdAndRevogadoEmIsNull(patient.getId()))
        .thenReturn(false);

    assertEquals(PatientAccessGuard.AccessStatus.CONSENT_REVOKED, guard.status(patient));
    assertEquals("privacy_access_blocked", assertThrows(ApiException.class,
        () -> guard.requireDoctorAccess(patient)).getCodigo());
    assertEquals("consent_revoked", assertThrows(ApiException.class,
        () -> guard.requireProcessingConsent(patient)).getCodigo());

    patient.setDeletionRequestedAt(Instant.now());
    assertEquals(PatientAccessGuard.AccessStatus.DELETION_REQUESTED, guard.status(patient));
    assertEquals("account_deletion_requested", assertThrows(ApiException.class,
        () -> guard.requireProcessingConsent(patient)).getCodigo());
  }
}
