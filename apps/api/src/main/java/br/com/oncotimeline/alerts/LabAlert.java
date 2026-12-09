package br.com.oncotimeline.alerts;

import br.com.oncotimeline.documents.Document;
import br.com.oncotimeline.documents.LabResult;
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
import java.math.BigDecimal;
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
 * Durable doctor-only critical lab alert (Phase 4). The snapshot survives
 * lab-result replacement; {@code labResult} is nulled by the database when
 * the originating row is replaced and reconciliation points it at the new
 * row or auto-resolves the alert.
 */
@Entity
@Table(name = "lab_alerts")
@Getter
@Setter
@NoArgsConstructor
public class LabAlert {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "patient_id", nullable = false)
  private Patient patient;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "doctor_id", nullable = false)
  private Doctor doctor;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "document_id", nullable = false)
  private Document document;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "lab_result_id")
  private LabResult labResult;

  @Column(name = "rule_code", nullable = false)
  private String ruleCode;

  @Column(name = "parameter_code", nullable = false)
  private String parameterCode;

  @Column(name = "parameter_name", nullable = false)
  private String parameterName;

  @Column(name = "value_numeric", nullable = false, precision = 20, scale = 6)
  private BigDecimal valueNumeric;

  @Column(name = "comparator", nullable = false)
  private String comparator = "=";

  @Column(name = "unit", nullable = false)
  private String unit;

  @Column(name = "threshold_numeric", nullable = false, precision = 20, scale = 6)
  private BigDecimal thresholdNumeric;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.NAMED_ENUM)
  @Column(name = "status", nullable = false)
  private LabAlertStatus status = LabAlertStatus.ACTIVE;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.NAMED_ENUM)
  @Column(name = "source_state", nullable = false)
  private LabAlertSourceState sourceState;

  @CreationTimestamp
  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @UpdateTimestamp
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  @Column(name = "acknowledged_at")
  private Instant acknowledgedAt;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "acknowledged_by")
  private Doctor acknowledgedBy;

  @Column(name = "resolved_at")
  private Instant resolvedAt;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "resolved_by")
  private Doctor resolvedBy;

  /** Patient corrected an unseen alert: badge stays until doctor acks (M6). */
  @Column(name = "needs_doctor_review", nullable = false)
  private boolean needsDoctorReview;

  @Column(name = "review_reason")
  private String reviewReason;

  @Column(name = "extraction_legibility")
  private String extractionLegibility;

  @Column(name = "original_unit")
  private String originalUnit;

  @Column(name = "result_date")
  private LocalDate resultDate;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.NAMED_ENUM)
  @Column(name = "resolution_reason")
  private LabAlertResolutionReason resolutionReason;
}
