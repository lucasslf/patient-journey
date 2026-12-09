package br.com.oncotimeline.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.com.oncotimeline.common.ApiException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AuthAttemptLimiterTest {

  @Mock private AuthAttemptFailureRepository repository;
  private AuthAttemptLimiter limiter;

  @BeforeEach
  void setup() {
    limiter = new AuthAttemptLimiter(repository);
  }

  @Test
  void thresholdBlocksAndKeysAreHashed() {
    var bucket = AuthAttemptLimiter.loginIdentifier(" Maria@Example.com ");
    when(repository.countByScopeAndAttemptKeyAndFailedAtAfter(
        eq("login_identifier"), eq(bucket.key()), any()))
        .thenReturn((long) AuthAttemptLimiter.Scope.LOGIN_IDENTIFIER.maxFailures());
    ApiException error = assertThrows(ApiException.class,
        () -> limiter.reserve(List.of(bucket)));
    assertEquals(429, error.getStatus().value());
    assertEquals(64, bucket.key().length());
    assertFalse(bucket.key().contains("maria"));
    verify(repository).advisoryLock("login_identifier:" + bucket.key());
    verify(repository).deleteExpiredForKey(eq("login_identifier"), eq(bucket.key()), any());
  }

  @Test
  void reserveStoresOnlyHashReleaseDeletesAndResetClearsBucket() {
    var bucket = AuthAttemptLimiter.loginIp("203.0.113.10");
    var reservation = limiter.reserve(List.of(bucket));
    ArgumentCaptor<AuthAttemptFailure> captor =
        ArgumentCaptor.forClass(AuthAttemptFailure.class);
    verify(repository).save(captor.capture());
    assertEquals("login_ip", captor.getValue().getScope());
    assertEquals(bucket.key(), captor.getValue().getAttemptKey());
    assertFalse(captor.getValue().getAttemptKey().contains("203"));
    assertEquals(1, reservation.failureIds().size());

    limiter.release(reservation);
    verify(repository).deleteByIdIn(reservation.failureIds());

    limiter.reset(List.of(bucket));
    verify(repository).deleteForKey("login_ip", bucket.key());
  }

  @Test
  void reservedAttemptsCountImmediatelyAgainstBudget() {
    // M10: a burst reserves rows before password verification, so the
    // count seen by the next concurrent attempt already includes them.
    var bucket = AuthAttemptLimiter.loginIdentifier("maria@example.com");
    when(repository.countByScopeAndAttemptKeyAndFailedAtAfter(
        eq("login_identifier"), eq(bucket.key()), any()))
        .thenReturn(0L, (long) AuthAttemptLimiter.Scope.LOGIN_IDENTIFIER.maxFailures());
    limiter.reserve(List.of(bucket));
    ApiException error = assertThrows(ApiException.class,
        () -> limiter.reserve(List.of(bucket)));
    assertEquals(429, error.getStatus().value());
  }

  @Test
  void cleanupIsBoundedAndStoreFailureFailsClosed() {
    when(repository.deleteExpiredBatch(any(), anyInt())).thenReturn(7);
    assertEquals(7, limiter.cleanupExpired(Instant.now()));
    verify(repository).deleteExpiredBatch(any(), eq(AuthAttemptLimiter.CLEANUP_BATCH_SIZE));

    when(repository.countByScopeAndAttemptKeyAndFailedAtAfter(any(), any(), any()))
        .thenThrow(new IllegalStateException("db down"));
    ApiException error = assertThrows(ApiException.class, () -> limiter.reserve(
        List.of(AuthAttemptLimiter.passwordChangeIp("203.0.113.10"))));
    assertEquals(503, error.getStatus().value());
    assertEquals("auth_limiter_unavailable", error.getCodigo());
  }
}
