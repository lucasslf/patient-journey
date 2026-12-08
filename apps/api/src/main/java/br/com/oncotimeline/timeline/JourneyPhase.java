package br.com.oncotimeline.timeline;

import br.com.oncotimeline.documents.DocumentCategory;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Journey-map blocks from PRD RF-20.
 *
 * <p>The mapping is organizational only: it groups an item by its recorded
 * manual-event type or document category. It does not assert that the patient
 * clinically entered, completed, or remains in a phase. Types that do not map
 * cleanly stay ungrouped instead of being forced into a phase.
 */
public enum JourneyPhase {
  INVESTIGATION("investigation"),
  DIAGNOSIS("diagnosis"),
  STAGING("staging"),
  LOCAL_TREATMENT("local_treatment"),
  SYSTEMIC_TREATMENT("systemic_treatment"),
  FOLLOW_UP("follow_up");

  private final String label;

  JourneyPhase(String label) {
    this.label = label;
  }

  @JsonValue
  public String getLabel() {
    return label;
  }

  public static JourneyPhase forEventType(ManualEventType type) {
    return switch (type) {
      case LAB_EXAM -> INVESTIGATION;
      case BIOPSY -> DIAGNOSIS;
      case IMAGING_EXAM -> STAGING;
      case SURGERY, RADIOTHERAPY -> LOCAL_TREATMENT;
      case CHEMOTHERAPY, IMMUNOTHERAPY, TARGETED_THERAPY, HORMONE_THERAPY,
          BONE_MARROW_TRANSPLANT -> SYSTEMIC_TREATMENT;
      case MEDICAL_CONSULTATION -> FOLLOW_UP;
      case HOSPITALIZATION, HOSPITAL_DISCHARGE, TRANSFUSION, PROCEDURE -> null;
    };
  }

  public static JourneyPhase forDocumentCategory(DocumentCategory category) {
    if (category == null) {
      return null;
    }
    return switch (category) {
      case LABORATORY -> INVESTIGATION;
      case PATHOLOGY, IMMUNOHISTOCHEMISTRY, MOLECULAR_TEST -> DIAGNOSIS;
      case IMAGING -> STAGING;
    };
  }
}
