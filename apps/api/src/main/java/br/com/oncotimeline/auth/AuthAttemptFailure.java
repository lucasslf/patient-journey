package br.com.oncotimeline.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One failed auth attempt. attempt_key is hashed; no raw identifier/IP. */
@Entity
@Table(name = "auth_attempt_failures")
@Getter
@Setter
@NoArgsConstructor
public class AuthAttemptFailure {

  @Id
  private UUID id;

  @Column(nullable = false, length = 40)
  private String scope;

  @Column(name = "attempt_key", nullable = false, length = 64)
  private String attemptKey;

  @Column(name = "failed_at", nullable = false)
  private Instant failedAt;
}
