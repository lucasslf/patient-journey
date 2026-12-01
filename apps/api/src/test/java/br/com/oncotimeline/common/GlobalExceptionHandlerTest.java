package br.com.oncotimeline.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Prova o formato de erro do contrato sem subir a aplicação. */
class GlobalExceptionHandlerTest {

  @RestController
  static class StubController {
    @GetMapping("/stub/erro")
    public String erro() {
      throw new ApiException(HttpStatus.CONFLICT, "limite_vagas",
          "Você já ocupa as 5 vagas do piloto.");
    }
  }

  private final MockMvc mockMvc = MockMvcBuilders
      .standaloneSetup(new StubController())
      .setControllerAdvice(new GlobalExceptionHandler())
      .build();

  @Test
  void apiExceptionViraCorpoDeErroDoContrato() throws Exception {
    mockMvc.perform(get("/stub/erro").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.erro.codigo").value("limite_vagas"))
        .andExpect(jsonPath("$.erro.mensagem")
            .value("Você já ocupa as 5 vagas do piloto."));
  }

  @Test
  void statusDoApiExceptionEhRespeitado() {
    ApiException erro = new ApiException(HttpStatus.GONE, "convite_invalido", "Expirado.");
    assertEquals(HttpStatus.GONE, erro.getStatus());
    assertEquals("convite_invalido", erro.getCodigo());
  }
}
