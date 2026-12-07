package br.com.oncotimeline.documents;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** The five MVP document categories (PRD RF-07). */
public enum DocumentCategory {
  LABORATORY("laboratory"),
  IMAGING("imaging"),
  PATHOLOGY("pathology"),
  IMMUNOHISTOCHEMISTRY("immunohistochemistry"),
  MOLECULAR_TEST("molecular_test");

  private final String label;

  DocumentCategory(String label) {
    this.label = label;
  }

  @JsonValue
  public String getLabel() {
    return label;
  }

  @JsonCreator
  public static DocumentCategory fromLabel(String label) {
    for (DocumentCategory category : values()) {
      if (category.label.equals(label)) {
        return category;
      }
    }
    throw new IllegalArgumentException("Unknown document category: " + label);
  }
}
