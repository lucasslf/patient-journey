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
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Trilha de auditoria, append-only (plano técnico §7.1). UPDATE e DELETE são
 * barrados por trigger no banco; correção se faz com um novo evento.
 */
@Entity
@Table(name = "audit_log")
@Getter
@Setter
@NoArgsConstructor
public class AuditLog {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @CreationTimestamp
  @Column(name = "criado_em", nullable = false, updatable = false)
  private Instant criadoEm;

  // Nulo só em `falha_login` (ator desconhecido — a autenticação falhou).
  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.NAMED_ENUM)
  @Column(name = "ator_tipo")
  private AtorTipo atorTipo;

  @Column(name = "ator_id")
  private UUID atorId;

  @Column(name = "acao", nullable = false)
  private String acao;

  @Column(name = "resource_tipo", nullable = false)
  private String resourceTipo;

  @Column(name = "resource_id")
  private String resourceId;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "patient_id")
  private Patient patient;

  /** JSON (texto) com IP, device, user-agent e resumo do diff, conforme o evento. */
  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "metadados", nullable = false)
  private String metadados = "{}";

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.NAMED_ENUM)
  @Column(name = "resultado", nullable = false)
  private AuditResultado resultado = AuditResultado.OK;
}
