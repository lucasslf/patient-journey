package br.com.oncotimeline.termos;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Termo de consentimento vigente (público, para a tela de cadastro). */
@RestController
@RequestMapping("/termos/consentimento")
public class TermoController {

  private final TermoConsentimentoService termoService;

  public TermoController(TermoConsentimentoService termoService) {
    this.termoService = termoService;
  }

  @GetMapping("/atual")
  public ResponseEntity<TermoResponse> atual() {
    return ResponseEntity.ok(new TermoResponse(
        termoService.getVersao(), termoService.getTexto(), termoService.getHash()));
  }

  public record TermoResponse(String versao, String texto, String hash) {
  }
}
