package br.com.oncotimeline.alerts;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * How far human validation had progressed when the alert was last
 * reconciled. EXTRACTED means the badge fired on AI extraction before the
 * patient confirmed it; the doctor UI labels that state explicitly.
 */
public enum LabAlertSourceState {
  EXTRACTED("extracted"),
  PATIENT_CONFIRMED("patient_confirmed"),
  DOCTOR_VALIDATED("doctor_validated");

  private final String label;

  LabAlertSourceState(String label) {
    this.label = label;
  }

  @JsonValue
  public String getLabel() {
    return label;
  }

  @JsonCreator
  public static LabAlertSourceState fromLabel(String label) {
    for (LabAlertSourceState state : values()) {
      if (state.label.equals(label) || state.name().equalsIgnoreCase(label)) {
        return state;
      }
    }
    throw new IllegalArgumentException("Unknown lab alert source state: " + label);
  }
}
