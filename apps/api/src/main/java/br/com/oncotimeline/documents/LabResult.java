package br.com.oncotimeline.documents;

import br.com.oncotimeline.domain.Patient;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
import org.hibernate.annotations.UpdateTimestamp;

/** One normalized objective laboratory parameter from a document. */
@Entity
@Table(name = "lab_results")
@Getter
@Setter
@NoArgsConstructor
public class LabResult {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "document_id", nullable = false)
  private Document document;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "patient_id", nullable = false)
  private Patient patient;

  @Column(name = "parameter_code", nullable = false)
  private String parameterCode;

  @Column(name = "parameter_name", nullable = false)
  private String parameterName;

  @Column(name = "value_numeric", precision = 20, scale = 6)
  private BigDecimal valueNumeric;

  @Column(name = "value_text")
  private String valueText;

  @Column(name = "comparator", nullable = false)
  private String comparator = "=";

  @Column(name = "unit")
  private String unit;

  @Column(name = "original_value")
  private String originalValue;

  @Column(name = "original_unit")
  private String originalUnit;

  @Column(name = "reference_low", precision = 20, scale = 6)
  private BigDecimal referenceLow;

  @Column(name = "reference_high", precision = 20, scale = 6)
  private BigDecimal referenceHigh;

  @Column(name = "reference_text")
  private String referenceText;

  @Column(name = "result_date")
  private LocalDate resultDate;

  @CreationTimestamp
  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @UpdateTimestamp
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;
}
