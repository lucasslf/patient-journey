package br.com.oncotimeline.auth;

import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.domain.PapelUsuario;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Refresh-token cookie + CSRF origin guard for the cookie-authenticated
 * auth endpoints.
 *
 * <p>The patient PWA and doctor web share one origin (CloudFront), so the
 * refresh cookie is role-scoped ({@code oncotimeline_refresh_paciente} /
 * {@code oncotimeline_refresh_medico}): a browser can hold both sessions
 * without one app overwriting the other, and a role-mismatch login revokes
 * and clears only its own role cookie. Clients select the cookie with the
 * {@code X-Session-App} header; the token itself is still validated
 * server-side and its role must match the selected app.
 *
 * <p>CSRF defense is layered: SameSite=Strict, an exact configured
 * Origin/Referer allowlist (no wildcard), and JSON-only bodies. Deployed
 * environments must configure {@code AUTH_ALLOWED_ORIGINS} with the exact
 * HTTPS origin; empty fails closed. Local HTTP development must explicitly
 * set {@code AUTH_COOKIE_SECURE=false} and list the local origin — deployed
 * defaults stay Secure.
 */
@Component
public class AuthCookieManager {

  public static final String SESSION_APP_HEADER = "X-Session-App";
  static final String COOKIE_PATH = "/api/auth";

  private final boolean cookieSecure;
  private final Set<String> allowedOrigins;
  private final long refreshValidityDays;

  public AuthCookieManager(
      @Value("${app.auth.cookie-secure:true}") boolean cookieSecure,
      @Value("${app.auth.allowed-origins:}") String allowedOriginsCsv,
      @Value("${app.jwt.refresh-token-validity-days:30}") long refreshValidityDays) {
    this.cookieSecure = cookieSecure;
    this.allowedOrigins = Arrays.stream(
            allowedOriginsCsv == null ? new String[0] : allowedOriginsCsv.split(","))
        .map(String::trim)
        .map(AuthCookieManager::stripTrailingSlash)
        .filter(origin -> !origin.isEmpty())
        .collect(Collectors.toUnmodifiableSet());
    this.refreshValidityDays = refreshValidityDays;
  }

  public String setCookieHeader(PapelUsuario papel, String refreshPlain) {
    return cookie(papel, refreshPlain, refreshValidityDays * 24 * 3600).toString();
  }

  public String clearCookieHeader(PapelUsuario papel) {
    return cookie(papel, "", 0).toString();
  }

  private ResponseCookie cookie(PapelUsuario papel, String value, long maxAgeSeconds) {
    return ResponseCookie.from(cookieName(papel), value)
        .httpOnly(true)
        .secure(cookieSecure)
        .sameSite("Strict")
        .path(COOKIE_PATH)
        .maxAge(maxAgeSeconds)
        .build();
  }

  public static String cookieName(PapelUsuario papel) {
    return papel == PapelUsuario.MEDICO
        ? "oncotimeline_refresh_medico"
        : "oncotimeline_refresh_paciente";
  }

  /** Role selected by the client app, or null when missing/invalid. */
  public PapelUsuario sessionApp(HttpServletRequest request) {
    String header = request.getHeader(SESSION_APP_HEADER);
    if (header == null) {
      return null;
    }
    return switch (header.trim().toLowerCase()) {
      case "medico" -> PapelUsuario.MEDICO;
      case "paciente" -> PapelUsuario.PACIENTE;
      default -> null;
    };
  }

  public String refreshCookieValue(HttpServletRequest request, PapelUsuario papel) {
    Cookie[] cookies = request.getCookies();
    if (cookies == null || papel == null) {
      return null;
    }
    String name = cookieName(papel);
    for (Cookie cookie : cookies) {
      if (name.equals(cookie.getName()) && cookie.getValue() != null
          && !cookie.getValue().isBlank()) {
        return cookie.getValue();
      }
    }
    return null;
  }

  /**
   * Rejects cookie-authenticated auth calls whose Origin (or, when absent,
   * Referer) is not an exact configured origin. Browsers always send Origin
   * on same-origin POST fetch; a cross-site form/fetch cannot forge it.
   */
  public void requireAllowedOrigin(HttpServletRequest request) {
    String origin = request.getHeader(HttpHeaders.ORIGIN);
    if (origin == null || origin.isBlank()) {
      origin = originOfReferer(request.getHeader(HttpHeaders.REFERER));
    }
    if (origin == null || !allowedOrigins.contains(stripTrailingSlash(origin.trim()))) {
      throw new ApiException(HttpStatus.FORBIDDEN, "origem_nao_permitida",
          "Origem não permitida para esta solicitação.");
    }
  }

  private static String originOfReferer(String referer) {
    if (referer == null || referer.isBlank()) {
      return null;
    }
    try {
      URI uri = URI.create(referer.trim());
      if (uri.getScheme() == null || uri.getHost() == null) {
        return null;
      }
      String origin = uri.getScheme() + "://" + uri.getHost();
      return uri.getPort() >= 0 ? origin + ":" + uri.getPort() : origin;
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private static String stripTrailingSlash(String value) {
    return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
  }
}
