package br.com.oncotimeline.cadastro;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Cadastro do paciente via convite + validação do convite (US-02, US-03). */
@RestController
public class CadastroController {

  private final CadastroService cadastroService;

  public CadastroController(CadastroService cadastroService) {
    this.cadastroService = cadastroService;
  }

  @GetMapping("/convites/{token}/validar")
  public ResponseEntity<CadastroDtos.ValidarConvite> validar(
      @PathVariable String token) {
    return ResponseEntity.ok(cadastroService.validarToken(token));
  }

  @PostMapping("/cadastro")
  public ResponseEntity<CadastroDtos.CadastroResponse> cadastrar(
      @RequestParam("token") String token,
      @Valid @RequestBody CadastroDtos.PacienteCadastro request) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(cadastroService.cadastrar(token, request));
  }
}
