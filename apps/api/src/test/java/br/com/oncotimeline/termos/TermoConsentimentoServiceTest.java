package br.com.oncotimeline.termos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.oncotimeline.common.CryptoUtils;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

class TermoConsentimentoServiceTest {

  private final TermoConsentimentoService termo = new TermoConsentimentoService(
      new ClassPathResource("termo-consentimento/2026-11-30-v1.txt"));

  @Test
  void termoCarregaComVersaoEHashConsistentes() {
    assertEquals("2026-11-30-v1", termo.getVersao());
    assertTrue(termo.getTexto().contains("LGPD"));
    assertEquals(64, termo.getHash().length());
    // O hash é o SHA-256 do texto exato exibido ao paciente.
    assertEquals(CryptoUtils.sha256Hex(termo.getTexto()), termo.getHash());
  }
}
