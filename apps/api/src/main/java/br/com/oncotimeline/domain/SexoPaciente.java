package br.com.oncotimeline.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum SexoPaciente {
  FEMININO("feminino"),
  MASCULINO("masculino"),
  OUTRO("outro"),
  PREFIRO_NAO_INFORMAR("prefiro_nao_informar");

  private final String label;

  SexoPaciente(String label) {
    this.label = label;
  }

  @JsonValue
  public String getLabel() {
    return label;
  }

  @JsonCreator
  public static SexoPaciente fromLabel(String label) {
    for (SexoPaciente sexo : values()) {
      if (sexo.label.equals(label)) {
        return sexo;
      }
    }
    throw new IllegalArgumentException("Sexo desconhecido: " + label);
  }
}
