package br.com.oncotimeline.documents;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** Document upload/extraction lifecycle. */
public enum DocumentStatus {
  PENDING_UPLOAD("pending_upload"),
  RECEIVED("received"),
  QUEUED("queued"),
  PROCESSING("processing"),
  EXTRACTED("extracted"),
  CONFIRMED("confirmed"),
  FAILED("failed"),
  UPLOAD_EXPIRED("upload_expired");

  private final String label;

  DocumentStatus(String label) {
    this.label = label;
  }

  @JsonValue
  public String getLabel() {
    return label;
  }

  @JsonCreator
  public static DocumentStatus fromLabel(String label) {
    for (DocumentStatus status : values()) {
      if (status.label.equals(label)) {
        return status;
      }
    }
    throw new IllegalArgumentException("Unknown document status: " + label);
  }
}
