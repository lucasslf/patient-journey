package br.com.oncotimeline.common;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class BCryptHashGeneratorTest {

  @Test
  void hashesLongPasswordAtCost12() {
    String hash = BCryptHashGenerator.hash("correct horse battery".toCharArray());
    assertTrue(hash.startsWith("$2a$12$") || hash.startsWith("$2b$12$"));
    assertTrue(new BCryptPasswordEncoder(12).matches("correct horse battery", hash));
  }

  @Test
  void rejectsShortPassword() {
    assertThrows(IllegalArgumentException.class,
        () -> BCryptHashGenerator.hash("short".toCharArray()));
  }
}
