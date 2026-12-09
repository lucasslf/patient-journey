package br.com.oncotimeline.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace;
import org.springframework.test.context.ActiveProfiles;

/**
 * Adversarial M11 repository tests against real PostgreSQL in CI: the
 * refresh claim is atomic (exactly one winner) and family revocation
 * kills the live successor after reuse of a rotated token.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = Replace.NONE)
@ActiveProfiles("test")
class RefreshTokenRepositoryTest {

  @Autowired private UserRepository userRepository;
  @Autowired private RefreshTokenRepository refreshTokenRepository;

  @Test
  void claimHasExactlyOneWinnerAndFamilyRevokeKillsSuccessor() {
    User user = new User();
    user.setEmail("refresh.family@teste.br");
    user.setSenhaHash("hash");
    user.setPapel(PapelUsuario.PACIENTE);
    user.setAtivo(true);
    userRepository.save(user);

    UUID familyId = UUID.randomUUID();
    RefreshToken rotated = token(user, familyId, "hash-rotated");
    RefreshToken successor = token(user, familyId, "hash-successor");
    RefreshToken otherFamily = token(user, UUID.randomUUID(), "hash-other");

    Instant now = Instant.now();
    assertEquals(1, refreshTokenRepository.claimByTokenHash("hash-rotated", now));
    // Second claim of the same token loses: reuse, not a forked session.
    assertEquals(0, refreshTokenRepository.claimByTokenHash("hash-rotated", now));

    // Reuse response revokes the successor but not other families.
    assertEquals(1, refreshTokenRepository.revokeFamily(familyId, now));
    assertNotNull(refreshTokenRepository.findById(successor.getId())
        .orElseThrow().getRevogadoEm());
    assertEquals(null, refreshTokenRepository.findById(otherFamily.getId())
        .orElseThrow().getRevogadoEm());
    assertNotNull(refreshTokenRepository.findById(rotated.getId())
        .orElseThrow().getRevogadoEm());
  }

  private RefreshToken token(User user, UUID familyId, String hash) {
    RefreshToken token = new RefreshToken();
    token.setUser(user);
    token.setFamilyId(familyId);
    token.setTokenHash(hash);
    token.setExpiraEm(Instant.now().plusSeconds(3600));
    return refreshTokenRepository.saveAndFlush(token);
  }
}
