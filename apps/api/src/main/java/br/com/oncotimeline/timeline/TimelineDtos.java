package br.com.oncotimeline.timeline;

import br.com.oncotimeline.documents.Document;
import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.DocumentStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** API payloads for manual events and the shared patient/doctor timeline. */
public final class TimelineDtos {

  private TimelineDtos() {
  }

  public record ManualEventRequest(
      @NotNull(message = "Informe o tipo do evento.")
      ManualEventType eventType,
      @NotNull(message = "Informe a data do evento.")
      LocalDate eventDate,
      @Size(max = 120, message = "O título deve ter no máximo 120 caracteres.")
      String title) {
  }

  /**
   * Doctor complement for a manual event. This detail appears on the shared
   * timeline, so it is patient-visible factual detail only: never
   * interpretation, clinical guidance, an alert, or report text.
   */
  public record DoctorComplementRequest(
      @Size(max = 500, message = "O detalhe deve ter no máximo 500 caracteres.")
      String detail) {
  }

  public record ManualEventView(
      UUID id,
      UUID patientId,
      ManualEventType eventType,
      LocalDate eventDate,
      String title,
      String doctorComplement,
      Instant doctorComplementedAt,
      UUID doctorComplementedBy,
      Instant createdAt,
      Instant updatedAt) {

    public static ManualEventView of(ManualEvent event) {
      return new ManualEventView(
          event.getId(),
          event.getPatient().getId(),
          event.getEventType(),
          event.getEventDate(),
          event.getTitle(),
          event.getDoctorComplement(),
          event.getDoctorComplementedAt(),
          event.getDoctorComplementedBy() == null
              ? null
              : event.getDoctorComplementedBy().getId(),
          event.getCreatedAt(),
          event.getUpdatedAt());
    }
  }

  public record ManualEventList(
      List<ManualEventView> events,
      long total,
      int page,
      int size) {
  }

  /**
   * One shared timeline item. The same type is returned to patient and linked
   * doctor; doctor-only extraction data, alerts, conclusions, comments, and
   * report flags do not exist in this shape.
   */
  public record TimelineItem(
      UUID id,
      String origin,
      LocalDate date,
      String type,
      String title,
      String detail,
      UUID documentId,
      DocumentCategory documentCategory,
      DocumentStatus documentStatus,
      JourneyPhase journeyPhase,
      Instant createdAt) {

    public static TimelineItem of(ManualEvent event) {
      return new TimelineItem(
          event.getId(),
          "manual",
          event.getEventDate(),
          event.getEventType().getLabel(),
          event.getTitle(),
          event.getDoctorComplement(),
          null,
          null,
          null,
          JourneyPhase.forEventType(event.getEventType()),
          event.getCreatedAt());
    }

    public static TimelineItem of(Document document) {
      return new TimelineItem(
          document.getId(),
          "upload",
          document.getDocumentDate(),
          document.getCategory() == null ? "document" : document.getCategory().getLabel(),
          document.getTitle(),
          null,
          document.getId(),
          document.getCategory(),
          document.getStatus(),
          JourneyPhase.forDocumentCategory(document.getCategory()),
          document.getCreatedAt());
    }
  }

  public record TimelineList(
      List<TimelineItem> items,
      long total,
      int page,
      int size) {
  }
}
