package br.com.oncotimeline.auth;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuthAttemptFailureRepository
    extends JpaRepository<AuthAttemptFailure, UUID> {

  long countByScopeAndAttemptKeyAndFailedAtAfter(
      String scope, String attemptKey, Instant after);

  @Modifying
  @Query("""
      delete from AuthAttemptFailure f
      where f.scope = :scope and f.attemptKey = :attemptKey and f.failedAt <= :cutoff
      """)
  int deleteExpiredForKey(
      @Param("scope") String scope,
      @Param("attemptKey") String attemptKey,
      @Param("cutoff") Instant cutoff);

  @Modifying
  @Query("""
      delete from AuthAttemptFailure f
      where f.scope = :scope and f.attemptKey = :attemptKey
      """)
  int deleteForKey(@Param("scope") String scope, @Param("attemptKey") String attemptKey);

  @Modifying
  @Query("delete from AuthAttemptFailure f where f.id in :ids")
  int deleteByIdIn(@Param("ids") Collection<UUID> ids);

  /** Transaction-scoped advisory lock: serializes check/record per bucket. */
  @Query(value = "select pg_advisory_xact_lock(hashtextextended(:lockKey, 0))",
      nativeQuery = true)
  Object advisoryLock(@Param("lockKey") String lockKey);

  @Modifying
  @Query(value = """
      delete from auth_attempt_failures
      where id in (
        select id from auth_attempt_failures
        where failed_at <= :cutoff
        order by failed_at asc
        limit :batchSize)
      """, nativeQuery = true)
  int deleteExpiredBatch(
      @Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);
}
