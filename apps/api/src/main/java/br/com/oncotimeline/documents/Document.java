package br.com.oncotimeline.documents;

import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.Patient;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/**
 * A patient-owned uploaded document. Objective extracted data and doctor-only
 * extracted data are separate columns so patient DTOs cannot accidentally
 * serialize interpretation or conclusions.
 */
@Entity
@Table(name = "documents")
@Getter
@Setter
@NoArgsConstructor
public class Document {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "patient_id", nullable = false)
  private Patient patient;

  @Column(name = "title", nullable = false)
  private String title;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.NAMED_ENUM)
  @Column(name = "category")
  private DocumentCategory category;

  @Column(name = "document_date")
  private LocalDate documentDate;

  @Column(name = "original_filename", nullable = false)
  private String originalFilename;

  @Column(name = "content_type", nullable = false)
  private String contentType;

  @Column(name = "size_bytes", nullable = false)
  private long sizeBytes;

  @Column(name = "storage_key", nullable = false, unique = true)
  private String storageKey;

  @Column(name = "storage_etag")
  private String storageEtag;

  @Column(name = "storage_version_id")
  private String storageVersionId;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.NAMED_ENUM)
  @Column(name = "status", nullable = false)
  private DocumentStatus status = DocumentStatus.PENDING_UPLOAD;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "objective_data", nullable = false)
  private String objectiveData = "{}";

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "doctor_only_data", nullable = false)
  private String doctorOnlyData = "{}";

  @Column(name = "extraction_error")
  private String extractionError;

  /** clear/partial/illegible from extraction (M7); null before extraction. */
  @Column(name = "extraction_legibility")
  private String extractionLegibility;

  @Column(name = "upload_expires_at", nullable = false)
  private Instant uploadExpiresAt;

  @Column(name = "uploaded_at")
  private Instant uploadedAt;

  @Column(name = "queued_at")
  private Instant queuedAt;

  @Column(name = "extraction_started_at")
  private Instant extractionStartedAt;

  @Column(name = "extracted_at")
  private Instant extractedAt;

  @Column(name = "patient_confirmed_at")
  private Instant patientConfirmedAt;

  @Column(name = "doctor_validated_at")
  private Instant doctorValidatedAt;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "doctor_validated_by")
  private Doctor doctorValidatedBy;

  /** Doctor-only review flags (RF-24); never serialize to the patient. */
  @Column(name = "doctor_relevant", nullable = false)
  private boolean doctorRelevant;

  @Column(name = "include_in_report", nullable = false)
  private boolean includeInReport;

  @Column(name = "extraction_claim_token")
  private UUID extractionClaimToken;

  @Column(name = "extraction_claimed_at")
  private Instant extractionClaimedAt;

  @Column(name = "extraction_attempts", nullable = false)
  private int extractionAttempts;

  @Column(name = "enqueue_claim_token")
  private UUID enqueueClaimToken;

  @Column(name = "enqueue_claimed_at")
  private Instant enqueueClaimedAt;

  @CreationTimestamp
  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @UpdateTimestamp
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;
}
