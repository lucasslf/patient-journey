package br.com.oncotimeline.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

  Optional<RefreshToken> findByTokenHash(String tokenHash);

  /**
   * Atomically claims a live token for rotation/logout (M11): exactly one
   * concurrent caller updates the row; everyone else sees 0 and must treat
   * the presentation as reuse of an already-revoked token.
   */
  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query("""
      update RefreshToken r
      set r.revogadoEm = :revokedAt
      where r.tokenHash = :tokenHash and r.revogadoEm is null
      """)
  int claimByTokenHash(
      @Param("tokenHash") String tokenHash, @Param("revokedAt") Instant revokedAt);

  /** Reuse response: kill every still-live token in the rotation family. */
  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query("""
      update RefreshToken r
      set r.revogadoEm = :revokedAt
      where r.familyId = :familyId and r.revogadoEm is null
      """)
  int revokeFamily(
      @Param("familyId") UUID familyId, @Param("revokedAt") Instant revokedAt);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query("""
      update RefreshToken r
      set r.revogadoEm = :revokedAt
      where r.user.id = :userId and r.revogadoEm is null
      """)
  int revokeAllForUser(@Param("userId") UUID userId, @Param("revokedAt") Instant revokedAt);
}
