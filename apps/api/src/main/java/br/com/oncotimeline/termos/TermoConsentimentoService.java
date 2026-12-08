package br.com.oncotimeline.termos;

import br.com.oncotimeline.common.CryptoUtils;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

/**
 * Termo de consentimento vigente (LGPD art. 11, I). O texto vive em
 * src/main/resources/termo-consentimento/; a versão é o nome do arquivo e o
 * hash é o SHA-256 do texto exato exibido ao paciente. A tela de cadastro
 * exibe este texto e devolve versão + hash no POST /cadastro.
 *
 * ATENÇÃO: o texto atual é um rascunho. Requer revisão de advogado antes
 * do piloto (plano técnico §7). Uma nova versão é um novo arquivo (a
 * versão antiga fica registrada nos consent_records já concedidos).
 */
@Service
public class TermoConsentimentoService {

  private final String versao;
  private final String texto;
  private final String hash;

  public TermoConsentimentoService(
      @Value("classpath:termo-consentimento/2026-12-08-v2.txt") Resource termo) {
    try {
      this.texto = termo.getContentAsString(StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException("Não foi possível ler o termo de consentimento.", e);
    }
    this.versao = "2026-12-08-v2";
    this.hash = CryptoUtils.sha256Hex(texto);
  }

  public String getVersao() {
    return versao;
  }

  public String getTexto() {
    return texto;
  }

  public String getHash() {
    return hash;
  }
}
