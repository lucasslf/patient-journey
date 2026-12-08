package br.com.oncotimeline.documents;

import br.com.oncotimeline.security.SecurityUtils;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Linked-doctor document read/download and validation API (US-09). */
@RestController
@RequestMapping("/doctor")
@PreAuthorize("hasRole('MEDICO')")
public class DoctorDocumentController {

  private final DocumentService documentService;

  public DoctorDocumentController(DocumentService documentService) {
    this.documentService = documentService;
  }

  @GetMapping("/patients/{patientId}/documents")
  public ResponseEntity<DocumentDtos.DoctorDocumentList> listPatientDocuments(
      @PathVariable UUID patientId,
      @RequestParam(required = false) String query,
      @RequestParam(required = false) DocumentCategory category,
      @RequestParam(required = false) DocumentStatus status,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
      LocalDate fromDate,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
      LocalDate toDate,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size) {
    return ResponseEntity.ok(documentService.listDoctorDocuments(
        SecurityUtils.currentUserId(), patientId, query, category, status,
        fromDate, toDate, page, size));
  }

  @GetMapping("/documents/{documentId}")
  public ResponseEntity<DocumentDtos.DoctorDocument> get(@PathVariable UUID documentId) {
    return ResponseEntity.ok(
        documentService.getDoctorDocument(SecurityUtils.currentUserId(), documentId));
  }

  @PostMapping("/documents/{documentId}/download-url")
  public ResponseEntity<DocumentDtos.DownloadUrl> downloadUrl(@PathVariable UUID documentId) {
    return ResponseEntity.ok(
        documentService.doctorDownloadUrl(SecurityUtils.currentUserId(), documentId));
  }

  @PatchMapping("/documents/{documentId}/review-flags")
  public ResponseEntity<DocumentDtos.DoctorDocument> reviewFlags(
      @PathVariable UUID documentId,
      @Valid @RequestBody DocumentDtos.DoctorReviewFlagsRequest request) {
    return ResponseEntity.ok(documentService.updateDoctorReviewFlags(
        SecurityUtils.currentUserId(), documentId, request));
  }

  @PostMapping("/documents/{documentId}/validate")
  public ResponseEntity<DocumentDtos.DoctorDocument> validate(
      @PathVariable UUID documentId,
      @Valid @RequestBody DocumentDtos.DoctorValidationRequest request) {
    return ResponseEntity.ok(documentService.validateDoctorDocument(
        SecurityUtils.currentUserId(), documentId, request));
  }
}
