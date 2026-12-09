package br.com.oncotimeline.domain;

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
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/**
 * Perfil do paciente. Um médico responsável por paciente no MVP (RF-05).
 * tratamento_atual é campo editável do médico (decisão fechada 2026-11-30).
 */
@Entity
@Table(name = "patients")
@DynamicUpdate
@Getter
@Setter
@NoArgsConstructor
public class Patient {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @OneToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "user_id", nullable = false, unique = true)
  private User user;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "doctor_id", nullable = false)
  private Doctor doctor;

  @Column(name = "nome", nullable = false)
  private String nome;

  @Column(name = "data_nascimento", nullable = false)
  private LocalDate dataNascimento;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.NAMED_ENUM)
  @Column(name = "sexo", nullable = false)
  private SexoPaciente sexo;

  @Column(name = "telefone", nullable = false)
  private String telefone;

  @Column(name = "email")
  private String email;

  @Column(name = "cidade", nullable = false)
  private String cidade;

  @Column(name = "diagnostico_informado")
  private String diagnosticoInformado;

  @Column(name = "diagnostico_validado")
  private String diagnosticoValidado;

  @Column(name = "tratamento_atual")
  private String tratamentoAtual;

  @Column(name = "medico_assistente")
  private String medicoAssistente;

  @Column(name = "servico_referencia")
  private String servicoReferencia;

  /**
   * Discharge/archive by the linked doctor: doctor clinical access ends and
   * the pilot slot frees immediately. doctor_id keeps the original pair so
   * only that same doctor can relink; patient data/rights are untouched.
   */
  @Column(name = "discharged_at")
  private Instant dischargedAt;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "discharged_by_doctor_id")
  private Doctor dischargedByDoctor;

  /** LGPD deletion request: access is blocked immediately, purge is deferred. */
  @Column(name = "deletion_requested_at")
  private Instant deletionRequestedAt;

  @Column(name = "purge_after")
  private Instant purgeAfter;

  /** Lease timestamp for the idempotent purge job; stale leases can retry. */
  @Column(name = "purge_started_at")
  private Instant purgeStartedAt;

  /**
   * Optimistic-lock version. A stale writer (for example a clinical-profile
   * update racing discharge or a deletion request) must fail with a conflict
   * instead of writing its old discharge/deletion fields back.
   */
  @Version
  @Column(name = "version", nullable = false)
  private long version;

  @CreationTimestamp
  @Column(name = "criado_em", nullable = false, updatable = false)
  private Instant criadoEm;

  @UpdateTimestamp
  @Column(name = "atualizado_em", nullable = false)
  private Instant atualizadoEm;
}
