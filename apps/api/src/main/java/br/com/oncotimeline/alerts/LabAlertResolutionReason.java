package br.com.oncotimeline.alerts;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** Why an alert stopped being open. History is preserved, never deleted. */
public enum LabAlertResolutionReason {
  CORRECTED_VALUE("corrected_value"),
  RESULT_REMOVED("result_removed"),
  EXTRACTION_FAILED("extraction_failed"),
  DOCTOR_RESOLVED("doctor_resolved");

  private final String label;

  LabAlertResolutionReason(String label) {
    this.label = label;
  }

  @JsonValue
  public String getLabel() {
    return label;
  }

  @JsonCreator
  public static LabAlertResolutionReason fromLabel(String label) {
    for (LabAlertResolutionReason reason : values()) {
      if (reason.label.equals(label) || reason.name().equalsIgnoreCase(label)) {
        return reason;
      }
    }
    throw new IllegalArgumentException("Unknown lab alert resolution reason: " + label);
  }
}
