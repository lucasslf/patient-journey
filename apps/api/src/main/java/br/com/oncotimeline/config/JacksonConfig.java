package br.com.oncotimeline.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Boot 4 only auto-configures the Jackson 3 ObjectMapper (tools.jackson).
 * The API uses Jackson 2 (jjwt-jackson depends on it), so the
 * com.fasterxml bean has to be declared by hand — without it, AuditService
 * can't be constructed and the application fails to start.
 */
@Configuration
public class JacksonConfig {

  @Bean
  public ObjectMapper objectMapper() {
    return new ObjectMapper().findAndRegisterModules();
  }
}
