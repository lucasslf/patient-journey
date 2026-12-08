package br.com.oncotimeline.privacy;

import br.com.oncotimeline.security.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Patient-only LGPD rights endpoints. */
@RestController
@PreAuthorize("hasRole('PACIENTE')")
public class PatientPrivacyController {

  private final PatientPrivacyService privacyService;

  public PatientPrivacyController(PatientPrivacyService privacyService) {
    this.privacyService = privacyService;
  }

  @GetMapping("/me/privacy")
  public PrivacyDtos.PrivacyStatus status() {
    return privacyService.status(SecurityUtils.currentUserId());
  }

  @GetMapping(value = "/me/dados", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<PrivacyDtos.DataExport> exportData() {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header(HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment()
                .filename("patient-journey-dados.json")
                .build().toString())
        .body(privacyService.exportData(SecurityUtils.currentUserId()));
  }

  @PostMapping("/me/revogar-consentimento")
  public PrivacyDtos.PrivacyStatus revokeConsent() {
    return privacyService.revokeConsent(SecurityUtils.currentUserId());
  }

  @PostMapping("/me/consentimento")
  public PrivacyDtos.PrivacyStatus reconsent(
      @Valid @RequestBody PrivacyDtos.ReconsentRequest request) {
    return privacyService.reconsent(SecurityUtils.currentUserId(), request);
  }

  @DeleteMapping("/me/conta")
  public PrivacyDtos.DeletionRequested requestDeletion(
      @Valid @RequestBody PrivacyDtos.DeleteAccountRequest request) {
    return privacyService.requestDeletion(SecurityUtils.currentUserId(), request);
  }
}
