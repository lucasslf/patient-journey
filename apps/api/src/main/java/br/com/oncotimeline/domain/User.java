package br.com.oncotimeline.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/** Identidade de login (médico ou paciente). Um login por pessoa; sem papel de admin. */
@Entity
@Table(name = "users")
@Getter
@Setter
@NoArgsConstructor
public class User {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @Column(name = "email", nullable = false)
  private String email;

  @Column(name = "senha_hash", nullable = false)
  private String senhaHash;

  // Postgres enum (papel_usuario): @Enumerated sozinho liga como VARCHAR e
  // o Postgres recusa. NAMED_ENUM liga com o tipo enum do banco.
  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.NAMED_ENUM)
  @Column(name = "papel", nullable = false)
  private PapelUsuario papel;

  @Column(name = "ativo", nullable = false)
  private boolean ativo = true;

  // Operator-seeded accounts (doctor onboarding / assisted reset) start
  // true: the API allows only password change/logout until replaced.
  @Column(name = "must_change_password", nullable = false)
  private boolean mustChangePassword = false;

  @CreationTimestamp
  @Column(name = "criado_em", nullable = false, updatable = false)
  private Instant criadoEm;

  @UpdateTimestamp
  @Column(name = "atualizado_em", nullable = false)
  private Instant atualizadoEm;

  @Column(name = "ultimo_login_em")
  private Instant ultimoLoginEm;
}
