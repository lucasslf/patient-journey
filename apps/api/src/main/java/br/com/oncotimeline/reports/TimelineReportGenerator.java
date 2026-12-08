package br.com.oncotimeline.reports;

import br.com.oncotimeline.documents.Document;
import br.com.oncotimeline.documents.DocumentCategory;
import br.com.oncotimeline.documents.DocumentStatus;
import br.com.oncotimeline.documents.LabResult;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.SexoPaciente;
import br.com.oncotimeline.timeline.ManualEvent;
import br.com.oncotimeline.timeline.ManualEventType;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Deterministic report template from recorded data only. It never creates a
 * clinical interpretation, diagnosis, prognosis, or conduct suggestion.
 */
@Component
public class TimelineReportGenerator {

  private static final ZoneId BRAZIL_ZONE = ZoneId.of("America/Sao_Paulo");
  private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");
  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
  private static final Set<ManualEventType> TREATMENT_EVENTS = Set.of(
      ManualEventType.SURGERY, ManualEventType.CHEMOTHERAPY,
      ManualEventType.RADIOTHERAPY, ManualEventType.IMMUNOTHERAPY,
      ManualEventType.TARGETED_THERAPY, ManualEventType.HORMONE_THERAPY,
      ManualEventType.BONE_MARROW_TRANSPLANT, ManualEventType.PROCEDURE);
  private static final Set<ManualEventType> INTERCURRENCE_EVENTS = Set.of(
      ManualEventType.HOSPITALIZATION, ManualEventType.HOSPITAL_DISCHARGE,
      ManualEventType.TRANSFUSION);

  private final ObjectMapper objectMapper;

  public TimelineReportGenerator(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  public Generated generate(
      Patient patient, LocalDate periodStart, LocalDate periodEnd,
      List<Document> documents, List<ManualEvent> events,
      Map<UUID, List<LabResult>> labResultsByDocument) {
    List<Document> sortedDocuments = documents.stream()
        .sorted(Comparator.comparing(Document::getDocumentDate)
            .thenComparing(Document::getCreatedAt).thenComparing(Document::getId))
        .toList();
    List<ManualEvent> sortedEvents = events.stream()
        .sorted(Comparator.comparing(ManualEvent::getEventDate)
            .thenComparing(ManualEvent::getCreatedAt).thenComparing(ManualEvent::getId))
        .toList();
    List<ReportSnapshot.Item> items = timelineItems(sortedDocuments, sortedEvents);
    int included = (int) sortedDocuments.stream().filter(Document::isIncludeInReport).count();
    int relevant = (int) sortedDocuments.stream().filter(Document::isDoctorRelevant).count();
    ReportSnapshot snapshot = new ReportSnapshot(
        patient.getNome(), periodStart, periodEnd, sortedDocuments.size(),
        sortedEvents.size(), included, relevant, items);
    String content = content(patient, periodStart, periodEnd, sortedDocuments,
        sortedEvents, items, labResultsByDocument);
    return new Generated(content, snapshot);
  }

  public record Generated(String content, ReportSnapshot snapshot) {
  }

  private String content(
      Patient patient, LocalDate periodStart, LocalDate periodEnd,
      List<Document> documents, List<ManualEvent> events,
      List<ReportSnapshot.Item> items,
      Map<UUID, List<LabResult>> labResultsByDocument) {
    StringBuilder out = new StringBuilder();
    out.append("Relatório da linha do tempo\n");
    out.append("Período: ").append(periodLabel(periodStart, periodEnd)).append("\n");
    out.append("Rascunho gerado a partir dos registros do Patient Journey. ")
        .append("Ferramenta de organização; não substitui a avaliação médica. ")
        .append("Confira e edite antes de exportar.\n\n");

    section(out, "1. Identificação");
    line(out, "Paciente", patient.getNome());
    line(out, "Data de nascimento", format(patient.getDataNascimento()));
    line(out, "Idade na geração", age(patient) + " anos");
    line(out, "Sexo", sexLabel(patient.getSexo()));
    line(out, "Cidade", patient.getCidade());
    line(out, "Médico assistente", valueOrAbsent(patient.getMedicoAssistente()));
    line(out, "Serviço de referência", valueOrAbsent(patient.getServicoReferencia()));
    out.append('\n');

    section(out, "2. Diagnóstico");
    line(out, "Diagnóstico informado", valueOrAbsent(patient.getDiagnosticoInformado()));
    line(out, "Diagnóstico validado", valueOrAbsent(patient.getDiagnosticoValidado()));
    out.append('\n');

    section(out, "3. Linha do tempo resumida");
    if (items.isEmpty()) {
      absent(out);
    } else {
      for (ReportSnapshot.Item item : items) {
        out.append("- ").append(format(item.date())).append(" — ")
            .append(item.label());
        if (hasText(item.detail())) {
          out.append(": ").append(item.detail());
        }
        out.append('\n');
      }
    }
    out.append('\n');

    section(out, "4. Documentos analisados");
    out.append("Todos os documentos datados do período são listados. ")
        .append("Documentos marcados para o relatório aparecem destacados; ")
        .append("documentos sem data não entram até a data ser informada.\n");
    if (documents.isEmpty()) {
      absent(out);
    } else {
      for (Document document : documents) {
        out.append("- ").append(format(document.getDocumentDate())).append(" — ")
            .append(document.getTitle()).append(" (")
            .append(categoryLabel(document.getCategory())).append("; ")
            .append(statusLabel(document.getStatus())).append(")");
        if (document.isIncludeInReport()) {
          out.append(" [incluir no relatório]");
        }
        if (document.isDoctorRelevant()) {
          out.append(" [relevante]");
        }
        out.append('\n');
      }
    }
    out.append('\n');

    section(out, "5. Anatomopatológico e biomarcadores");
    List<Document> pathology = documents.stream()
        .filter(document -> document.getCategory() == DocumentCategory.PATHOLOGY
            || document.getCategory() == DocumentCategory.IMMUNOHISTOCHEMISTRY
            || document.getCategory() == DocumentCategory.MOLECULAR_TEST)
        .toList();
    appendDocuments(out, pathology, labResultsByDocument, true);
    out.append('\n');

    section(out, "6. Exames de imagem e laboratoriais relevantes");
    List<Document> relevantExams = documents.stream()
        .filter(document -> document.getCategory() == DocumentCategory.IMAGING
            || document.getCategory() == DocumentCategory.LABORATORY)
        .filter(document -> document.isDoctorRelevant() || document.isIncludeInReport())
        .toList();
    if (relevantExams.isEmpty()) {
      out.append("Sem registro marcado como relevante ou para o relatório no período. ")
          .append("Os demais exames do período estão listados em Documentos analisados.\n");
    } else {
      appendDocuments(out, relevantExams, labResultsByDocument, false);
    }
    out.append('\n');

    section(out, "7. Tratamentos realizados");
    appendEvents(out, events.stream()
        .filter(event -> TREATMENT_EVENTS.contains(event.getEventType())).toList());
    out.append('\n');

    section(out, "8. Tratamento atual");
    out.append(valueOrAbsent(patient.getTratamentoAtual())).append("\n\n");

    section(out, "9. Internações e intercorrências");
    appendEvents(out, events.stream()
        .filter(event -> INTERCURRENCE_EVENTS.contains(event.getEventType())).toList());
    out.append('\n');

    section(out, "10. Anexo visual");
    out.append("A imagem da linha do tempo acompanha o PDF exportado e também ")
        .append("pode ser baixada separadamente em PNG.\n");
    return out.toString();
  }

  private void appendDocuments(
      StringBuilder out, List<Document> documents,
      Map<UUID, List<LabResult>> labResultsByDocument, boolean includeDoctorOnly) {
    if (documents.isEmpty()) {
      absent(out);
      return;
    }
    for (Document document : documents) {
      out.append("- ").append(format(document.getDocumentDate())).append(" — ")
          .append(document.getTitle()).append(" (")
          .append(categoryLabel(document.getCategory())).append(")");
      if (document.isIncludeInReport()) {
        out.append(" [incluir no relatório]");
      }
      if (document.isDoctorRelevant()) {
        out.append(" [relevante]");
      }
      out.append('\n');
      appendObjectiveData(out, document);
      List<LabResult> results = labResultsByDocument.getOrDefault(document.getId(), List.of());
      for (LabResult result : results) {
        out.append("  - ").append(result.getParameterName()).append(": ")
            .append(labValue(result));
        if (hasText(result.getReferenceText())) {
          out.append(" (referência: ").append(result.getReferenceText()).append(')');
        } else if (result.getReferenceLow() != null || result.getReferenceHigh() != null) {
          out.append(" (referência: ")
              .append(number(result.getReferenceLow())).append("–")
              .append(number(result.getReferenceHigh())).append(')');
        }
        out.append('\n');
      }
      if (includeDoctorOnly) {
        appendDoctorOnlyData(out, document);
      }
    }
  }

  private void appendObjectiveData(StringBuilder out, Document document) {
    JsonNode data = parse(document.getObjectiveData());
    if (data == null || !data.isObject()) {
      return;
    }
    appendTextField(out, data, "examName", "Exame");
    appendTextField(out, data, "facilityName", "Local");
    appendTextField(out, data, "collectionDate", "Coleta");
    JsonNode fields = data.get("fields");
    if (fields != null && fields.isArray()) {
      for (JsonNode field : fields) {
        String name = text(field.get("name"));
        String value = text(field.get("value"));
        if (hasText(name) && hasText(value)) {
          out.append("  - ").append(name).append(": ").append(value).append('\n');
        }
      }
    }
  }

  private void appendDoctorOnlyData(StringBuilder out, Document document) {
    JsonNode data = parse(document.getDoctorOnlyData());
    if (data == null || !data.isObject()) {
      return;
    }
    String interpretation = text(data.get("interpretation"));
    String conclusion = text(data.get("conclusion"));
    if (hasText(interpretation)) {
      out.append("  - Interpretação registrada no documento: ")
          .append(interpretation).append('\n');
    }
    if (hasText(conclusion)) {
      out.append("  - Conclusão registrada no documento: ")
          .append(conclusion).append('\n');
    }
  }

  private void appendEvents(StringBuilder out, List<ManualEvent> events) {
    if (events.isEmpty()) {
      absent(out);
      return;
    }
    for (ManualEvent event : events) {
      out.append("- ").append(format(event.getEventDate())).append(" — ")
          .append(eventLabel(event.getEventType()));
      if (hasText(event.getTitle())) {
        out.append(": ").append(event.getTitle());
      }
      if (hasText(event.getDoctorComplement())) {
        out.append(" — ").append(event.getDoctorComplement());
      }
      out.append('\n');
    }
  }

  private List<ReportSnapshot.Item> timelineItems(
      List<Document> documents, List<ManualEvent> events) {
    List<SortableItem> sortable = new ArrayList<>();
    for (ManualEvent event : events) {
      String detail = hasText(event.getTitle()) ? event.getTitle() : event.getDoctorComplement();
      sortable.add(new SortableItem(event.getEventDate(), event.getCreatedAt().toString(),
          "manual", event.getId().toString(),
          new ReportSnapshot.Item(event.getEventDate(), eventLabel(event.getEventType()),
              detail, "manual")));
    }
    for (Document document : documents) {
      String detail = categoryLabel(document.getCategory());
      if (document.isIncludeInReport()) {
        detail += " · incluir no relatório";
      }
      sortable.add(new SortableItem(document.getDocumentDate(),
          document.getCreatedAt().toString(), "upload", document.getId().toString(),
          new ReportSnapshot.Item(document.getDocumentDate(), document.getTitle(),
              detail, "upload")));
    }
    return sortable.stream()
        .sorted(Comparator.comparing(SortableItem::date)
            .thenComparing(SortableItem::createdAt)
            .thenComparing(SortableItem::origin)
            .thenComparing(SortableItem::id))
        .map(SortableItem::item)
        .toList();
  }

  private record SortableItem(
      LocalDate date, String createdAt, String origin, String id,
      ReportSnapshot.Item item) {
  }

  private JsonNode parse(String json) {
    if (!hasText(json)) {
      return null;
    }
    try {
      return objectMapper.readTree(json);
    } catch (JsonProcessingException ignored) {
      return null;
    }
  }

  private void appendTextField(StringBuilder out, JsonNode data, String field, String label) {
    String value = text(data.get(field));
    if (hasText(value)) {
      out.append("  - ").append(label).append(": ").append(value).append('\n');
    }
  }

  private String text(JsonNode node) {
    return node != null && node.isTextual() ? node.asText().trim() : null;
  }

  private String labValue(LabResult result) {
    if (result.getValueNumeric() != null) {
      String comparator = result.getComparator() == null || "=".equals(result.getComparator())
          ? "" : result.getComparator() + " ";
      String unit = hasText(result.getUnit()) ? " " + result.getUnit() : "";
      return comparator + number(result.getValueNumeric()) + unit;
    }
    if (hasText(result.getValueText())) {
      return result.getValueText();
    }
    return hasText(result.getOriginalValue()) ? result.getOriginalValue() : "Sem valor registrado";
  }

  private String number(BigDecimal value) {
    if (value == null) {
      return "—";
    }
    NumberFormat format = NumberFormat.getNumberInstance(PT_BR);
    format.setMaximumFractionDigits(6);
    return format.format(value);
  }

  private int age(Patient patient) {
    return Math.max(0, Period.between(
        patient.getDataNascimento(), LocalDate.now(BRAZIL_ZONE)).getYears());
  }

  private String periodLabel(LocalDate start, LocalDate end) {
    if (start == null && end == null) {
      return "todo o período registrado";
    }
    if (start != null && end != null) {
      return format(start) + " a " + format(end);
    }
    return start != null ? "a partir de " + format(start) : "até " + format(end);
  }

  private void section(StringBuilder out, String title) {
    out.append(title).append('\n');
  }

  private void line(StringBuilder out, String label, String value) {
    out.append(label).append(": ").append(value).append('\n');
  }

  private void absent(StringBuilder out) {
    out.append("Sem registro no período.\n");
  }

  private String valueOrAbsent(String value) {
    return hasText(value) ? value.trim() : "Sem registro.";
  }

  private boolean hasText(String value) {
    return value != null && !value.isBlank();
  }

  private String format(LocalDate date) {
    return date == null ? "Data não informada" : DATE.format(date);
  }

  private String sexLabel(SexoPaciente sex) {
    return switch (sex) {
      case FEMININO -> "Feminino";
      case MASCULINO -> "Masculino";
      case OUTRO -> "Outro";
      case PREFIRO_NAO_INFORMAR -> "Prefiro não informar";
    };
  }

  private String categoryLabel(DocumentCategory category) {
    if (category == null) {
      return "Documento sem categoria";
    }
    return switch (category) {
      case LABORATORY -> "Laboratório";
      case IMAGING -> "Imagem";
      case PATHOLOGY -> "Anatomopatológico";
      case IMMUNOHISTOCHEMISTRY -> "Imuno-histoquímica";
      case MOLECULAR_TEST -> "Teste molecular";
    };
  }

  private String statusLabel(DocumentStatus status) {
    return switch (status) {
      case PENDING_UPLOAD -> "aguardando envio";
      case RECEIVED -> "recebido";
      case QUEUED -> "na fila de leitura";
      case PROCESSING -> "lendo o documento";
      case EXTRACTED -> "extraído, conferência opcional";
      case CONFIRMED -> "confirmado pelo paciente";
      case FAILED -> "não foi possível ler";
      case UPLOAD_EXPIRED -> "envio expirado";
    };
  }

  private String eventLabel(ManualEventType type) {
    return switch (type) {
      case MEDICAL_CONSULTATION -> "Consulta médica";
      case LAB_EXAM -> "Exame laboratorial";
      case IMAGING_EXAM -> "Exame de imagem";
      case BIOPSY -> "Biópsia";
      case SURGERY -> "Cirurgia";
      case CHEMOTHERAPY -> "Quimioterapia";
      case RADIOTHERAPY -> "Radioterapia";
      case IMMUNOTHERAPY -> "Imunoterapia";
      case TARGETED_THERAPY -> "Terapia alvo";
      case HORMONE_THERAPY -> "Hormonioterapia";
      case BONE_MARROW_TRANSPLANT -> "Transplante de medula óssea";
      case HOSPITALIZATION -> "Internação";
      case HOSPITAL_DISCHARGE -> "Alta hospitalar";
      case TRANSFUSION -> "Transfusão";
      case PROCEDURE -> "Procedimento";
    };
  }
}
