package br.com.oncotimeline.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum InviteStatus {
  PENDENTE("pendente"),
  ACEITO("aceito"),
  REVOGADO("revogado"),
  EXPIRADO("expirado");

  private final String label;

  InviteStatus(String label) {
    this.label = label;
  }

  @JsonValue
  public String getLabel() {
    return label;
  }

  @JsonCreator
  public static InviteStatus fromLabel(String label) {
    for (InviteStatus status : values()) {
      if (status.label.equals(label)) {
        return status;
      }
    }
    throw new IllegalArgumentException("Status de convite desconhecido: " + label);
  }
}
