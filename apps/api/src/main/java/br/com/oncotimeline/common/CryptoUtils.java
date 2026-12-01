package br.com.oncotimeline.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/** Utilitários criptográficos: tokens opacos e hashes SHA-256. */
public final class CryptoUtils {

  private static final SecureRandom RANDOM = new SecureRandom();

  private CryptoUtils() {
  }

  /** Gera um token opaco (32 bytes aleatórios, Base64 URL-safe sem padding). */
  public static String newSecureToken() {
    byte[] bytes = new byte[32];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  /** SHA-256 em hexadecimal minúsculo. O que vai ao banco; o valor em claro nunca é armazenado. */
  public static String sha256Hex(String value) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256")
          .digest(value.getBytes(StandardCharsets.UTF_8));
      StringBuilder hex = new StringBuilder(digest.length * 2);
      for (byte b : digest) {
        hex.append(String.format("%02x", b));
      }
      return hex.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 indisponível", e);
    }
  }
}
