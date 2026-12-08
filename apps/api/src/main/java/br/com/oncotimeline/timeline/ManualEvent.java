package br.com.oncotimeline.timeline;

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
 * A patient-recorded journey event. The optional doctor complement is shared
 * timeline detail, visible to the patient; it is not a doctor-only comment.
 */
@Entity
@Table(name = "manual_events")
@Getter
@Setter
@NoArgsConstructor
public class ManualEvent {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "patient_id", nullable = false)
  private Patient patient;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.NAMED_ENUM)
  @Column(name = "event_type", nullable = false)
  private ManualEventType eventType;

  @Column(name = "event_date", nullable = false)
  private LocalDate eventDate;

  @Column(name = "title")
  private String title;

  @Column(name = "doctor_complement")
  private String doctorComplement;

  @Column(name = "doctor_complemented_at")
  private Instant doctorComplementedAt;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "doctor_complemented_by")
  private Doctor doctorComplementedBy;

  @CreationTimestamp
  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @UpdateTimestamp
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;
}
