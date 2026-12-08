package br.com.oncotimeline.reports;

import br.com.oncotimeline.security.SecurityUtils;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Doctor-only timeline report API (Phase 5). Patient roles are rejected. */
@RestController
@RequestMapping("/doctor")
@PreAuthorize("hasRole('MEDICO')")
public class TimelineReportController {

  private final TimelineReportService reportService;

  public TimelineReportController(TimelineReportService reportService) {
    this.reportService = reportService;
  }

  @PostMapping("/patients/{patientId}/reports")
  public ResponseEntity<TimelineReportDtos.ReportView> create(
      @PathVariable UUID patientId,
      @Valid @RequestBody TimelineReportDtos.CreateReportRequest request) {
    return ResponseEntity.status(201).body(
        reportService.create(SecurityUtils.currentUserId(), patientId, request));
  }

  @GetMapping("/patients/{patientId}/reports")
  public ResponseEntity<TimelineReportDtos.ReportList> listForPatient(
      @PathVariable UUID patientId) {
    return ResponseEntity.ok(
        reportService.listForPatient(SecurityUtils.currentUserId(), patientId));
  }

  @GetMapping("/reports")
  public ResponseEntity<TimelineReportDtos.ReportList> listRecent() {
    return ResponseEntity.ok(reportService.listRecent(SecurityUtils.currentUserId()));
  }

  @GetMapping("/reports/{reportId}")
  public ResponseEntity<TimelineReportDtos.ReportView> get(@PathVariable UUID reportId) {
    return ResponseEntity.ok(reportService.get(SecurityUtils.currentUserId(), reportId));
  }

  @PatchMapping("/reports/{reportId}")
  public ResponseEntity<TimelineReportDtos.ReportView> update(
      @PathVariable UUID reportId,
      @Valid @RequestBody TimelineReportDtos.UpdateReportRequest request) {
    return ResponseEntity.ok(
        reportService.update(SecurityUtils.currentUserId(), reportId, request));
  }

  @PostMapping("/reports/{reportId}/regenerate")
  public ResponseEntity<TimelineReportDtos.ReportView> regenerate(
      @PathVariable UUID reportId) {
    return ResponseEntity.status(201).body(
        reportService.regenerate(SecurityUtils.currentUserId(), reportId));
  }

  @GetMapping(value = "/reports/{reportId}/export.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
  public ResponseEntity<byte[]> exportPdf(@PathVariable UUID reportId) {
    return download(reportService.exportPdf(SecurityUtils.currentUserId(), reportId),
        MediaType.APPLICATION_PDF, "relatorio-linha-do-tempo.pdf");
  }

  @GetMapping(value = "/reports/{reportId}/timeline.png", produces = MediaType.IMAGE_PNG_VALUE)
  public ResponseEntity<byte[]> exportPng(@PathVariable UUID reportId) {
    return download(reportService.exportPng(SecurityUtils.currentUserId(), reportId),
        MediaType.IMAGE_PNG, "linha-do-tempo.png");
  }

  private ResponseEntity<byte[]> download(byte[] bytes, MediaType type, String filename) {
    return ResponseEntity.ok()
        .contentType(type)
        .contentLength(bytes.length)
        .cacheControl(CacheControl.noStore())
        .header(HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename(filename).build().toString())
        .body(bytes);
  }
}
