package br.com.oncotimeline.alerts;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** Doctor-only critical lab alert lifecycle. ACTIVE drives the red badge. */
public enum LabAlertStatus {
  ACTIVE("active"),
  ACKNOWLEDGED("acknowledged"),
  RESOLVED("resolved");

  private final String label;

  LabAlertStatus(String label) {
    this.label = label;
  }

  @JsonValue
  public String getLabel() {
    return label;
  }

  @JsonCreator
  public static LabAlertStatus fromLabel(String label) {
    for (LabAlertStatus status : values()) {
      if (status.label.equals(label) || status.name().equalsIgnoreCase(label)) {
        return status;
      }
    }
    throw new IllegalArgumentException("Unknown lab alert status: " + label);
  }
}
