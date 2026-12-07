package br.com.oncotimeline.documents;

import org.springframework.context.annotation.Configuration;
import org.springframework.format.FormatterRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Binds document enum query parameters by their public API labels. */
@Configuration
public class DocumentWebConfig implements WebMvcConfigurer {

  @Override
  public void addFormatters(FormatterRegistry registry) {
    registry.addConverter(String.class, DocumentCategory.class, DocumentCategory::fromLabel);
    registry.addConverter(String.class, DocumentStatus.class, DocumentStatus::fromLabel);
  }
}
