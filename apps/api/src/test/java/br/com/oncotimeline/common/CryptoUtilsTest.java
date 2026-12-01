package br.com.oncotimeline.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CryptoUtilsTest {

  @Test
  void sha256HexConhecido() {
    // SHA-256 de "abc" (valor conhecido).
    assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        CryptoUtils.sha256Hex("abc"));
  }

  @Test
  void sha256HexTem64CaracteresHexadecimais() {
    String hash = CryptoUtils.sha256Hex("qualquer-valor");
    assertEquals(64, hash.length());
    assertTrue(hash.matches("[0-9a-f]+"));
  }

  @Test
  void tokensGeradosSaoDiferentesEUsoSeguroEmUrl() {
    String a = CryptoUtils.newSecureToken();
    String b = CryptoUtils.newSecureToken();
    assertNotEquals(a, b);
    // 32 bytes em Base64 URL-safe sem padding = 43 caracteres.
    assertEquals(43, a.length());
    assertTrue(a.matches("[A-Za-z0-9_-]+"));
  }
}
