package br.com.oncotimeline.auth;

import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.common.CryptoUtils;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * DB-backed shared auth attempt limiter (all API tasks see the same rows).
 *
 * <p>Buckets are keyed by SHA-256(scope + identifier/IP); raw e-mail, IP,
 * passwords, and PHI are never stored or logged. Attempts are reserved
 * atomically (M10): budget check and failure-row insert happen in one
 * REQUIRES_NEW transaction under per-bucket advisory locks, before the
 * password is verified, so a concurrent burst cannot all pass the check
 * and only record afterwards. A successful attempt releases its
 * reservation; a failed attempt keeps it as the recorded failure.
 *
 * <p>Fail-closed: if the limiter store is unavailable the auth attempt is
 * refused (503) rather than proceeding unlimited. The database is already
 * required for login, so this adds no new hard dependency in practice.
 */
@Service
public class AuthAttemptLimiter {

  public enum Scope {
    LOGIN_IDENTIFIER("login_identifier", 10, Duration.ofMinutes(15)),
    LOGIN_IP("login_ip", 30, Duration.ofMinutes(15)),
    PASSWORD_CHANGE_USER("password_change_user", 5, Duration.ofMinutes(15)),
    PASSWORD_CHANGE_IP("password_change_ip", 20, Duration.ofMinutes(15));

    private final String label;
    private final int maxFailures;
    private final Duration window;

    Scope(String label, int maxFailures, Duration window) {
      this.label = label;
      this.maxFailures = maxFailures;
      this.window = window;
    }

    public String label() {
      return label;
    }

    public int maxFailures() {
      return maxFailures;
    }

    public Duration window() {
      return window;
    }
  }

  /** One limiter bucket: scope plus the raw identifier/IP to be hashed. */
  public record Bucket(Scope scope, String identifier) {
    String key() {
      String normalized = identifier == null
          ? ""
          : identifier.trim().toLowerCase(Locale.ROOT);
      return CryptoUtils.sha256Hex(scope.label() + ":" + normalized);
    }
  }

  static final int CLEANUP_BATCH_SIZE = 1000;
  static final Duration RETENTION = Duration.ofDays(1);

  private final AuthAttemptFailureRepository repository;

  public AuthAttemptLimiter(AuthAttemptFailureRepository repository) {
    this.repository = repository;
  }

  public static Bucket loginIdentifier(String email) {
    return new Bucket(Scope.LOGIN_IDENTIFIER, email);
  }

  public static Bucket loginIp(String clientAddress) {
    return new Bucket(Scope.LOGIN_IP, clientAddress);
  }

  public static Bucket passwordChangeUser(UUID userId) {
    return new Bucket(Scope.PASSWORD_CHANGE_USER, userId.toString());
  }

  public static Bucket passwordChangeIp(String clientAddress) {
    return new Bucket(Scope.PASSWORD_CHANGE_IP, clientAddress);
  }

  /** Rows inserted by {@link #reserve}; released only on success. */
  public record Reservation(List<UUID> failureIds) {
  }

  /**
   * Atomically checks every bucket's budget and inserts a provisional
   * failure row per bucket. Throws 429 when any bucket is already at its
   * threshold (the whole reservation rolls back, recording nothing).
   * Callers must {@link #release} on success; on failure the rows stay
   * and are the recorded failures.
   */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public Reservation reserve(List<Bucket> buckets) {
    try {
      Instant now = Instant.now();
      // Deterministic lock order so overlapping bucket sets cannot deadlock.
      List<Bucket> ordered = buckets.stream()
          .sorted(java.util.Comparator.comparing(
              (Bucket bucket) -> bucket.scope().label() + ":" + bucket.key()))
          .toList();
      for (Bucket bucket : ordered) {
        lock(bucket);
        repository.deleteExpiredForKey(
            bucket.scope().label(), bucket.key(), now.minus(bucket.scope().window()));
        long failures = repository.countByScopeAndAttemptKeyAndFailedAtAfter(
            bucket.scope().label(), bucket.key(), now.minus(bucket.scope().window()));
        if (failures >= bucket.scope().maxFailures()) {
          throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "muitas_tentativas",
              "Muitas tentativas. Aguarde alguns minutos e tente novamente.");
        }
      }
      List<UUID> ids = new java.util.ArrayList<>();
      for (Bucket bucket : ordered) {
        AuthAttemptFailure failure = new AuthAttemptFailure();
        failure.setId(UUID.randomUUID());
        failure.setScope(bucket.scope().label());
        failure.setAttemptKey(bucket.key());
        failure.setFailedAt(now);
        repository.save(failure);
        ids.add(failure.getId());
      }
      return new Reservation(List.copyOf(ids));
    } catch (ApiException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      throw unavailable(exception);
    }
  }

  /** Success path: remove the provisional rows inserted by reserve. */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void release(Reservation reservation) {
    if (reservation == null || reservation.failureIds().isEmpty()) {
      return;
    }
    try {
      repository.deleteByIdIn(reservation.failureIds());
    } catch (RuntimeException exception) {
      throw unavailable(exception);
    }
  }

  /** Success clears only the named buckets (identifier/user, not IP). */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void reset(List<Bucket> buckets) {
    try {
      for (Bucket bucket : buckets) {
        lock(bucket);
        repository.deleteForKey(bucket.scope().label(), bucket.key());
      }
    } catch (RuntimeException exception) {
      throw unavailable(exception);
    }
  }

  @Scheduled(cron = "0 41 * * * *", zone = "America/Sao_Paulo")
  @Transactional
  public void scheduledCleanup() {
    cleanupExpired(Instant.now());
  }

  /** Bounded cleanup of rows older than every limiter window. */
  @Transactional
  public int cleanupExpired(Instant now) {
    return repository.deleteExpiredBatch(now.minus(RETENTION), CLEANUP_BATCH_SIZE);
  }

  private void lock(Bucket bucket) {
    repository.advisoryLock(bucket.scope().label() + ":" + bucket.key());
  }

  private ApiException unavailable(RuntimeException cause) {
    ApiException exception = new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
        "auth_limiter_unavailable",
        "Não foi possível verificar as tentativas de acesso. Tente novamente.");
    exception.initCause(cause);
    return exception;
  }
}
