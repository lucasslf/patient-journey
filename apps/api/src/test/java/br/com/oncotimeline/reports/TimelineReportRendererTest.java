package br.com.oncotimeline.reports;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class TimelineReportRendererTest {

  @Test
  void rendersLongAccentedTextAndManyTimelineItems() {
    List<ReportSnapshot.Item> items = IntStream.range(0, 220)
        .mapToObj(index -> new ReportSnapshot.Item(
            LocalDate.of(2026, 1, 1).plusDays(index),
            "Internação e avaliação " + index, "Observação clínica registrada", "manual"))
        .toList();
    ReportSnapshot snapshot = new ReportSnapshot(
        "Maria da Conceição", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31),
        0, items.size(), 0, 0, items);
    byte[] png = new TimelineImageRenderer().render(snapshot);
    String longText = "Relatório da linha do tempo\n\n1. Identificação\n"
        + "Paciente: Maria da Conceição\n".repeat(250);
    byte[] pdf = new TimelinePdfRenderer().render(longText, png);

    assertTrue(png.length > 1_000);
    assertTrue(new String(pdf, 0, 4, StandardCharsets.US_ASCII).equals("%PDF"));
    assertTrue(pdf.length > 5_000);
  }

  @Test
  void rendersEmptyTimeline() {
    ReportSnapshot snapshot = new ReportSnapshot(
        "Maria Silva", null, null, 0, 0, 0, 0, List.of());
    assertTrue(new TimelineImageRenderer().render(snapshot).length > 1_000);
  }
}
