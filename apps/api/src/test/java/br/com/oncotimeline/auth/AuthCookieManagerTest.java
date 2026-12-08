package br.com.oncotimeline.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.domain.PapelUsuario;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class AuthCookieManagerTest {

  private final AuthCookieManager cookies = new AuthCookieManager(
      true, "https://staging.example.com, http://localhost:3000/", 30);

  @Test
  void setCookieIsHttpOnlySecureStrictAndScopedToAuthPath() {
    String header = cookies.setCookieHeader(PapelUsuario.PACIENTE, "refresh-plain");
    assertTrue(header.startsWith("oncotimeline_refresh_paciente=refresh-plain"));
    assertTrue(header.contains("Path=/api/auth"));
    assertTrue(header.contains("Max-Age=2592000"));
    assertTrue(header.contains("Secure"));
    assertTrue(header.contains("HttpOnly"));
    assertTrue(header.contains("SameSite=Strict"));
  }

  @Test
  void clearCookieExpiresImmediatelyWithSameAttributes() {
    String header = cookies.clearCookieHeader(PapelUsuario.MEDICO);
    assertTrue(header.startsWith("oncotimeline_refresh_medico=;"));
    assertTrue(header.contains("Max-Age=0"));
    assertTrue(header.contains("HttpOnly"));
    assertTrue(header.contains("SameSite=Strict"));
  }

  @Test
  void exactOriginIsAllowedAndCrossOriginIsRejected() {
    MockHttpServletRequest ok = new MockHttpServletRequest();
    ok.addHeader("Origin", "https://staging.example.com");
    cookies.requireAllowedOrigin(ok);

    MockHttpServletRequest evil = new MockHttpServletRequest();
    evil.addHeader("Origin", "https://evil.example.com");
    ApiException error = assertThrows(ApiException.class,
        () -> cookies.requireAllowedOrigin(evil));
    assertEquals(403, error.getStatus().value());
    assertEquals("origem_nao_permitida", error.getCodigo());
  }

  @Test
  void missingOriginFallsBackToRefererAndMissingBothFailsClosed() {
    MockHttpServletRequest referer = new MockHttpServletRequest();
    referer.addHeader("Referer", "http://localhost:3000/pt-BR/login.html");
    cookies.requireAllowedOrigin(referer);

    assertThrows(ApiException.class,
        () -> cookies.requireAllowedOrigin(new MockHttpServletRequest()));

    AuthCookieManager unconfigured = new AuthCookieManager(true, "", 30);
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader("Origin", "https://staging.example.com");
    assertThrows(ApiException.class, () -> unconfigured.requireAllowedOrigin(request));
  }

  @Test
  void sessionAppAndCookieSelectionAreRoleScoped() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(AuthCookieManager.SESSION_APP_HEADER, "medico");
    request.setCookies(
        new Cookie("oncotimeline_refresh_paciente", "patient-token"),
        new Cookie("oncotimeline_refresh_medico", "doctor-token"));
    assertEquals(PapelUsuario.MEDICO, cookies.sessionApp(request));
    assertEquals("doctor-token", cookies.refreshCookieValue(request, PapelUsuario.MEDICO));
    assertEquals("patient-token",
        cookies.refreshCookieValue(request, PapelUsuario.PACIENTE));

    MockHttpServletRequest invalid = new MockHttpServletRequest();
    invalid.addHeader(AuthCookieManager.SESSION_APP_HEADER, "admin");
    assertNull(cookies.sessionApp(invalid));
    assertNull(cookies.refreshCookieValue(invalid, null));
  }
}
