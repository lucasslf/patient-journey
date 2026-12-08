package br.com.oncotimeline.documents;

import br.com.oncotimeline.alerts.LabAlertStatus;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.format.FormatterRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Binds document enum query parameters by their public API labels. */
@Configuration
public class DocumentWebConfig implements WebMvcConfigurer {

  /** Shared with the extraction worker (document-core); plain Java, no Spring. */
  @Bean
  LabResultNormalizer labResultNormalizer() {
    return new LabResultNormalizer();
  }

  @Override
  public void addFormatters(FormatterRegistry registry) {
    registry.addConverter(String.class, DocumentCategory.class, DocumentCategory::fromLabel);
    registry.addConverter(String.class, DocumentStatus.class, DocumentStatus::fromLabel);
    registry.addConverter(String.class, LabAlertStatus.class, LabAlertStatus::fromLabel);
  }
}
