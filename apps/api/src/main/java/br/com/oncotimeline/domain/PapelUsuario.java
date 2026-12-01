package br.com.oncotimeline.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Papel do usuário. O rótulo do enum no banco é MAIÚSCULO (ver V1__init.sql)
 * e o JSON da API usa minúsculas (ver docs/openapi.yaml).
 */
public enum PapelUsuario {
  MEDICO("medico"),
  PACIENTE("paciente");

  private final String label;

  PapelUsuario(String label) {
    this.label = label;
  }

  @JsonValue
  public String getLabel() {
    return label;
  }

  @JsonCreator
  public static PapelUsuario fromLabel(String label) {
    for (PapelUsuario papel : values()) {
      if (papel.label.equals(label)) {
        return papel;
      }
    }
    throw new IllegalArgumentException("Papel desconhecido: " + label);
  }
}
