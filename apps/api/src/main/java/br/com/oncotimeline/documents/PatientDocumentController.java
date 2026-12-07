package br.com.oncotimeline.documents;

import br.com.oncotimeline.security.SecurityUtils;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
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

/** Patient document library and light-validation confirmation (US-04..US-08). */
@RestController
@RequestMapping("/documents")
@PreAuthorize("hasRole('PACIENTE')")
public class PatientDocumentController {

  private final DocumentService documentService;

  public PatientDocumentController(DocumentService documentService) {
    this.documentService = documentService;
  }

  @PostMapping("/uploads")
  public ResponseEntity<DocumentDtos.UploadCreated> createUpload(
      @Valid @RequestBody DocumentDtos.CreateUploadRequest request) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(documentService.createUpload(SecurityUtils.currentUserId(), request));
  }

  @PostMapping("/{documentId}/upload-url")
  public ResponseEntity<DocumentDtos.UploadUrl> refreshUploadUrl(
      @PathVariable UUID documentId) {
    return ResponseEntity.ok(
        documentService.refreshUploadUrl(SecurityUtils.currentUserId(), documentId));
  }

  @PostMapping("/{documentId}/complete-upload")
  public ResponseEntity<DocumentDtos.DocumentSummary> completeUpload(
      @PathVariable UUID documentId) {
    return ResponseEntity.ok(
        documentService.completeUpload(SecurityUtils.currentUserId(), documentId));
  }

  @GetMapping
  public ResponseEntity<DocumentDtos.DocumentList> list(
      @RequestParam(required = false) String query,
      @RequestParam(required = false) DocumentCategory category,
      @RequestParam(required = false) DocumentStatus status,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
      LocalDate fromDate,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
      LocalDate toDate,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size) {
    return ResponseEntity.ok(documentService.listPatientDocuments(
        SecurityUtils.currentUserId(), query, category, status, fromDate, toDate, page, size));
  }

  @GetMapping("/{documentId}")
  public ResponseEntity<DocumentDtos.PatientDocument> get(@PathVariable UUID documentId) {
    return ResponseEntity.ok(
        documentService.getPatientDocument(SecurityUtils.currentUserId(), documentId));
  }

  @PostMapping("/{documentId}/download-url")
  public ResponseEntity<DocumentDtos.DownloadUrl> downloadUrl(@PathVariable UUID documentId) {
    return ResponseEntity.ok(
        documentService.patientDownloadUrl(SecurityUtils.currentUserId(), documentId));
  }

  @PatchMapping("/{documentId}")
  public ResponseEntity<DocumentDtos.PatientDocument> update(
      @PathVariable UUID documentId,
      @Valid @RequestBody DocumentDtos.UpdateDocumentRequest request) {
    return ResponseEntity.ok(documentService.updatePatientDocument(
        SecurityUtils.currentUserId(), documentId, request));
  }

  @PostMapping("/{documentId}/confirm-extraction")
  public ResponseEntity<DocumentDtos.PatientDocument> confirmExtraction(
      @PathVariable UUID documentId,
      @Valid @RequestBody DocumentDtos.ConfirmExtractionRequest request) {
    return ResponseEntity.ok(documentService.confirmExtraction(
        SecurityUtils.currentUserId(), documentId, request));
  }
}
