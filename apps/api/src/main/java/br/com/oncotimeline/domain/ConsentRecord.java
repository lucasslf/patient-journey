package br.com.oncotimeline.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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

/** Consentimento LGPD explícito (art. 11, I): versão do termo + hash + quando. */
@Entity
@Table(name = "consent_records")
@Getter
@Setter
@NoArgsConstructor
public class ConsentRecord {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "patient_id", nullable = false)
  private Patient patient;

  @Column(name = "versao_termo", nullable = false)
  private String versaoTermo;

  @Column(name = "texto_hash", nullable = false)
  private String textoHash;

  @CreationTimestamp
  @Column(name = "concedido_em", nullable = false, updatable = false)
  private Instant concedidoEm;

  @Column(name = "revogado_em")
  private Instant revogadoEm;
}
