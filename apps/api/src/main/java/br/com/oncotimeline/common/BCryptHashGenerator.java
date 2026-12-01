package br.com.oncotimeline.common;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * Gera hashes BCrypt para o seed de médicos (o cadastro de médico não é um
 * endpoint da API na Fase 0 — ver apps/api/README.md).
 *
 * Uso: mvn -q exec:java
 *   -Dexec.mainClass="br.com.oncotimeline.common.BCryptHashGenerator"
 *   -Dexec.args="senha-do-medico"
 */
public final class BCryptHashGenerator {

  private BCryptHashGenerator() {
  }

  public static void main(String[] args) {
    if (args.length != 1 || args[0].isBlank()) {
      System.err.println("Uso: BCryptHashGenerator <senha>");
      System.exit(1);
    }
    System.out.println(new BCryptPasswordEncoder(12).encode(args[0]));
  }
}
