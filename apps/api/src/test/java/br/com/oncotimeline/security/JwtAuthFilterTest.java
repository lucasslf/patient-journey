package br.com.oncotimeline.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

class JwtAuthFilterTest {

  @Test
  void forcedPasswordChangeAllowsOnlyPasswordLogoutRefreshAndHealth() {
    assertTrue(allowed("/api/auth/password"));
    assertTrue(allowed("/api/auth/logout"));
    assertTrue(allowed("/api/auth/refresh"));
    assertTrue(allowed("/api/health"));
    assertFalse(allowed("/api/doctor/patients"));
    assertFalse(allowed("/api/documents"));
  }

  private static boolean allowed(String path) {
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getRequestURI()).thenReturn(path);
    return JwtAuthFilter.isAllowedWhilePasswordChangeRequired(request);
  }
}
