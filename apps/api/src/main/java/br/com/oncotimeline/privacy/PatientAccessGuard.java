package br.com.oncotimeline.privacy;

import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.domain.ConsentRecordRepository;
import br.com.oncotimeline.domain.Patient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Single choke point for provisional LGPD access semantics.
 *
 * <p>Active consent and no deletion request are required for doctor clinical
 * access and for new upload/extraction processing. Revocation/deletion does
 * not erase records immediately: patient export/deletion rights and legal
 * audit retention remain, while the doctor sees only a minimal placeholder.
 */
@Component
public class PatientAccessGuard {

  public enum AccessStatus {
    ACTIVE,
    CONSENT_REVOKED,
    DELETION_REQUESTED
  }

  private final ConsentRecordRepository consentRecordRepository;

  public PatientAccessGuard(ConsentRecordRepository consentRecordRepository) {
    this.consentRecordRepository = consentRecordRepository;
  }

  public AccessStatus status(Patient patient) {
    if (patient.getDeletionRequestedAt() != null) {
      return AccessStatus.DELETION_REQUESTED;
    }
    return consentRecordRepository.existsByPatientIdAndRevogadoEmIsNull(patient.getId())
        ? AccessStatus.ACTIVE
        : AccessStatus.CONSENT_REVOKED;
  }

  public boolean isActive(Patient patient) {
    return status(patient) == AccessStatus.ACTIVE;
  }

  public void requireDoctorAccess(Patient patient) {
    if (!isActive(patient)) {
      throw new ApiException(HttpStatus.FORBIDDEN, "privacy_access_blocked",
          "O acesso clínico a este paciente está indisponível por solicitação de privacidade.");
    }
  }

  public void requireProcessingConsent(Patient patient) {
    AccessStatus status = status(patient);
    if (status == AccessStatus.DELETION_REQUESTED) {
      throw new ApiException(HttpStatus.FORBIDDEN, "account_deletion_requested",
          "A exclusão desta conta foi solicitada. Novos envios estão bloqueados.");
    }
    if (status == AccessStatus.CONSENT_REVOKED) {
      throw new ApiException(HttpStatus.FORBIDDEN, "consent_revoked",
          "O consentimento foi revogado. Novos envios e leituras automáticas estão bloqueados.");
    }
  }
}
