package br.com.oncotimeline.common;

import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * Generates a BCrypt hash for operator-seeded doctor accounts.
 *
 * <p>The password is read from the console (or one stdin line when piped by
 * a password manager), never from argv, so it does not land in shell history
 * or the process list. See docs/doctor-onboarding.md.
 */
public final class BCryptHashGenerator {

  static final int MIN_PASSWORD_LENGTH = 12;

  private BCryptHashGenerator() {
  }

  public static void main(String[] args) throws IOException {
    if (args.length != 0) {
      System.err.println(
          "Usage: BCryptHashGenerator  # password is read from console/stdin, never argv");
      System.exit(1);
    }
    char[] password = readPassword();
    try {
      System.out.println(hash(password));
    } catch (IllegalArgumentException exception) {
      System.err.println(exception.getMessage());
      System.exit(1);
    } finally {
      Arrays.fill(password, '\0');
    }
  }

  static String hash(char[] password) {
    if (password == null || password.length < MIN_PASSWORD_LENGTH) {
      throw new IllegalArgumentException(
          "Password must have at least " + MIN_PASSWORD_LENGTH + " characters.");
    }
    return new BCryptPasswordEncoder(12).encode(new String(password));
  }

  private static char[] readPassword() throws IOException {
    Console console = System.console();
    if (console != null) {
      char[] first = console.readPassword("Doctor initial password: ");
      char[] second = console.readPassword("Confirm password: ");
      try {
        if (first == null || second == null || !Arrays.equals(first, second)) {
          throw new IllegalArgumentException("Passwords do not match.");
        }
        return Arrays.copyOf(first, first.length);
      } finally {
        if (first != null) {
          Arrays.fill(first, '\0');
        }
        if (second != null) {
          Arrays.fill(second, '\0');
        }
      }
    }
    BufferedReader reader =
        new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
    String line = reader.readLine();
    return line == null ? new char[0] : line.toCharArray();
  }
}
