package br.com.oncotimeline.config;

import br.com.oncotimeline.security.JwtAuthFilter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Segurança da API: stateless, JWT no header Authorization. O único cookie
 * é o refresh HttpOnly escopado a /api/auth; os endpoints de auth fazem a
 * checagem de origem (CSRF) em AuthCookieManager. Sem login por formulário.
 * O RBAC por papel é feito
 * com @PreAuthorize nos controllers + checagens de propriedade nos services
 * (ver docs/rbac.md).
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

  private static final String ERRO_NAO_AUTENTICADO =
      "{\"erro\":{\"codigo\":\"nao_autenticado\",\"mensagem\":\"Autenticação necessária.\"}}";
  private static final String ERRO_ACESSO_NEGADO =
      "{\"erro\":{\"codigo\":\"acesso_negado\",\"mensagem\":\"Você não tem acesso a este recurso.\"}}";

  @Bean
  public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthFilter jwtAuthFilter)
      throws Exception {
    return http
        .headers(headers -> headers
            .contentSecurityPolicy(csp -> csp.policyDirectives(
                "default-src 'none'; frame-ancestors 'none'; base-uri 'none'"))
            .frameOptions(frame -> frame.deny())
            .referrerPolicy(referrer -> referrer.policy(
                org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter
                    .ReferrerPolicy.NO_REFERRER)))
        .csrf(AbstractHttpConfigurer::disable)
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .sessionManagement(session -> session
            .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .exceptionHandling(exceptions -> exceptions
            .authenticationEntryPoint((request, response, authException) -> {
              response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
              response.setContentType("application/json");
              response.setCharacterEncoding("UTF-8");
              response.getWriter().write(ERRO_NAO_AUTENTICADO);
            })
            .accessDeniedHandler((request, response, accessDeniedException) -> {
              response.setStatus(HttpServletResponse.SC_FORBIDDEN);
              response.setContentType("application/json");
              response.setCharacterEncoding("UTF-8");
              response.getWriter().write(ERRO_ACESSO_NEGADO);
            }))
        .authorizeHttpRequests(auth -> auth
            .requestMatchers(HttpMethod.POST, "/auth/login", "/auth/refresh",
                "/auth/logout", "/cadastro")
            .permitAll()
            .requestMatchers(HttpMethod.GET, "/convites/*/validar",
                "/termos/consentimento/atual", "/health")
            .permitAll()
            .anyRequest().authenticated())
        .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
        .build();
  }

  @Bean
  public PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder(12);
  }
}
