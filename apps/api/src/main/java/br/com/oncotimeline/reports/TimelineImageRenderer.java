package br.com.oncotimeline.reports;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.springframework.stereotype.Component;

/** Server-side PNG visual annex from the report source snapshot. */
@Component
public class TimelineImageRenderer {

  static final int MAX_ITEMS = 120;
  private static final int WIDTH = 1400;
  private static final int MARGIN = 64;
  private static final int HEADER = 150;
  private static final int ROW = 76;
  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

  public byte[] render(ReportSnapshot snapshot) {
    System.setProperty("java.awt.headless", "true");
    List<ReportSnapshot.Item> items = snapshot.items() == null ? List.of() : snapshot.items();
    List<ReportSnapshot.Item> shown = items.stream().limit(MAX_ITEMS).toList();
    int omitted = Math.max(0, items.size() - shown.size());
    int bodyRows = Math.max(1, shown.size()) + (omitted > 0 ? 1 : 0);
    int height = HEADER + bodyRows * ROW + MARGIN;
    BufferedImage image = new BufferedImage(WIDTH, height, BufferedImage.TYPE_INT_RGB);
    Graphics2D graphics = image.createGraphics();
    try {
      graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
          RenderingHints.VALUE_ANTIALIAS_ON);
      graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
          RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
      graphics.setColor(Color.WHITE);
      graphics.fillRect(0, 0, WIDTH, height);
      graphics.setColor(new Color(24, 48, 64));
      graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 38));
      graphics.drawString("Linha do tempo", MARGIN, 62);
      graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 24));
      graphics.setColor(new Color(71, 85, 105));
      String subtitle = snapshot.patientName() + " · " + period(snapshot);
      graphics.drawString(truncate(graphics, subtitle, WIDTH - MARGIN * 2), MARGIN, 104);

      int lineX = MARGIN + 150;
      int startY = HEADER + 28;
      int endY = HEADER + Math.max(1, shown.size()) * ROW - 20;
      graphics.setColor(new Color(148, 163, 184));
      graphics.setStroke(new BasicStroke(4));
      graphics.drawLine(lineX, startY, lineX, Math.max(startY, endY));

      if (shown.isEmpty()) {
        graphics.setColor(new Color(71, 85, 105));
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 26));
        graphics.drawString("Sem registro no período.", lineX + 44, startY + 10);
      }
      for (int index = 0; index < shown.size(); index++) {
        ReportSnapshot.Item item = shown.get(index);
        int y = HEADER + index * ROW + 36;
        graphics.setColor(new Color(71, 85, 105));
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 22));
        graphics.drawString(DATE.format(item.date()), MARGIN, y);
        graphics.setColor("upload".equals(item.kind())
            ? new Color(14, 116, 144) : new Color(21, 101, 192));
        graphics.fillOval(lineX - 11, y - 18, 22, 22);
        graphics.setColor(new Color(15, 23, 42));
        graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 25));
        int textX = lineX + 44;
        int available = WIDTH - textX - MARGIN;
        graphics.drawString(truncate(graphics, safe(item.label()), available), textX, y);
        if (item.detail() != null && !item.detail().isBlank()) {
          graphics.setColor(new Color(71, 85, 105));
          graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 22));
          graphics.drawString(truncate(graphics, safe(item.detail()), available), textX, y + 32);
        }
      }
      graphics.setColor(new Color(71, 85, 105));
      graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 20));
      graphics.drawString(
          "Ferramenta de organização; não substitui a avaliação médica.",
          MARGIN, height - 24);
      if (omitted > 0) {
        int y = HEADER + shown.size() * ROW + 36;
        graphics.setColor(new Color(71, 85, 105));
        graphics.setFont(new Font(Font.SANS_SERIF, Font.ITALIC, 23));
        graphics.drawString("+ " + omitted + " item(ns) no texto do relatório.",
            lineX + 44, y);
      }
    } finally {
      graphics.dispose();
    }
    try {
      ByteArrayOutputStream output = new ByteArrayOutputStream();
      if (!ImageIO.write(image, "png", output)) {
        throw new IllegalStateException("PNG encoder unavailable");
      }
      return output.toByteArray();
    } catch (IOException exception) {
      throw new IllegalStateException("Could not render timeline PNG", exception);
    }
  }

  private String period(ReportSnapshot snapshot) {
    if (snapshot.periodStart() == null && snapshot.periodEnd() == null) {
      return "todo o período registrado";
    }
    if (snapshot.periodStart() != null && snapshot.periodEnd() != null) {
      return DATE.format(snapshot.periodStart()) + " a " + DATE.format(snapshot.periodEnd());
    }
    return snapshot.periodStart() != null
        ? "a partir de " + DATE.format(snapshot.periodStart())
        : "até " + DATE.format(snapshot.periodEnd());
  }

  private String truncate(Graphics2D graphics, String value, int maxWidth) {
    String text = safe(value);
    FontMetrics metrics = graphics.getFontMetrics();
    if (metrics.stringWidth(text) <= maxWidth) {
      return text;
    }
    String ellipsis = "…";
    int end = text.length();
    while (end > 0 && metrics.stringWidth(text.substring(0, end) + ellipsis) > maxWidth) {
      end--;
    }
    return text.substring(0, Math.max(0, end)) + ellipsis;
  }

  private String safe(String value) {
    return value == null ? "" : value.replaceAll("[\\r\\n\\t]+", " ").trim();
  }
}
