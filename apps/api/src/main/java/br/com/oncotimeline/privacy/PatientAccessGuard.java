package br.com.oncotimeline.privacy;

import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.domain.ConsentRecordRepository;
import br.com.oncotimeline.domain.Patient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Single choke point for doctor-access and processing semantics.
 *
 * <p>Doctor clinical access requires an active link (not discharged),
 * active consent, and no deletion request. Discharge precedence: revoking
 * consent or requesting deletion before discharge keeps the pilot slot
 * occupied until purge and discharge is refused; discharging first frees
 * the slot permanently for that link, even if the patient later revokes or
 * requests deletion.
 *
 * <p>Patient-owned processing (upload/extraction/confirmation) is governed
 * by consent/deletion only, not by discharge: after discharge the patient
 * keeps their account and factual data, pending extraction may finish, and
 * any alert rows stay invisible to the doctor until a same-doctor relink.
 */
@Component
public class PatientAccessGuard {

  public enum AccessStatus {
    ACTIVE,
    DISCHARGED,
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
    if (!hasActiveConsent(patient)) {
      return AccessStatus.CONSENT_REVOKED;
    }
    if (patient.getDischargedAt() != null) {
      return AccessStatus.DISCHARGED;
    }
    return AccessStatus.ACTIVE;
  }

  public boolean isActive(Patient patient) {
    return status(patient) == AccessStatus.ACTIVE;
  }

  public boolean hasActiveConsent(Patient patient) {
    return consentRecordRepository.existsByPatientIdAndRevogadoEmIsNull(patient.getId());
  }

  /** Consent/deletion gate for patient-owned processing; discharge passes. */
  public boolean hasProcessingConsent(Patient patient) {
    return patient.getDeletionRequestedAt() == null && hasActiveConsent(patient);
  }

  public void requireDoctorAccess(Patient patient) {
    AccessStatus status = status(patient);
    if (status == AccessStatus.DISCHARGED) {
      throw new ApiException(HttpStatus.FORBIDDEN, "patient_discharged",
          "Este paciente foi arquivado e o acesso clínico foi encerrado.");
    }
    if (status != AccessStatus.ACTIVE) {
      throw new ApiException(HttpStatus.FORBIDDEN, "privacy_access_blocked",
          "O acesso clínico a este paciente está indisponível por solicitação de privacidade.");
    }
  }

  public void requireProcessingConsent(Patient patient) {
    if (patient.getDeletionRequestedAt() != null) {
      throw new ApiException(HttpStatus.FORBIDDEN, "account_deletion_requested",
          "A exclusão desta conta foi solicitada. Novos envios estão bloqueados.");
    }
    if (!hasActiveConsent(patient)) {
      throw new ApiException(HttpStatus.FORBIDDEN, "consent_revoked",
          "O consentimento foi revogado. Novos envios e leituras automáticas estão bloqueados.");
    }
  }
}
