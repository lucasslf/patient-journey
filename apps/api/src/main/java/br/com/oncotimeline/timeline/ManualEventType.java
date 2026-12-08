package br.com.oncotimeline.timeline;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** Manual journey event types from PRD RF-16. */
public enum ManualEventType {
  MEDICAL_CONSULTATION("medical_consultation"),
  LAB_EXAM("lab_exam"),
  IMAGING_EXAM("imaging_exam"),
  BIOPSY("biopsy"),
  SURGERY("surgery"),
  CHEMOTHERAPY("chemotherapy"),
  RADIOTHERAPY("radiotherapy"),
  IMMUNOTHERAPY("immunotherapy"),
  TARGETED_THERAPY("targeted_therapy"),
  HORMONE_THERAPY("hormone_therapy"),
  BONE_MARROW_TRANSPLANT("bone_marrow_transplant"),
  HOSPITALIZATION("hospitalization"),
  HOSPITAL_DISCHARGE("hospital_discharge"),
  TRANSFUSION("transfusion"),
  PROCEDURE("procedure");

  private final String label;

  ManualEventType(String label) {
    this.label = label;
  }

  @JsonValue
  public String getLabel() {
    return label;
  }

  @JsonCreator
  public static ManualEventType fromLabel(String label) {
    for (ManualEventType type : values()) {
      if (type.label.equals(label)) {
        return type;
      }
    }
    throw new IllegalArgumentException("Unknown manual event type: " + label);
  }

  public static ManualEventType fromLabelOrNull(String label) {
    for (ManualEventType type : values()) {
      if (type.label.equals(label)) {
        return type;
      }
    }
    return null;
  }
}
