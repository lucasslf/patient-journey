package br.com.oncotimeline.auth;

import br.com.oncotimeline.domain.PapelUsuario;
import br.com.oncotimeline.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authentication: login, refresh, logout, password change. The access token
 * is returned in JSON (browser memory only); the rotating refresh token is
 * set only as an HttpOnly, SameSite=Strict cookie scoped to /api/auth.
 * Every endpoint here is origin-checked (CSRF) because cookies are involved.
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

  private final AuthService authService;
  private final AuthCookieManager cookies;
  private final AuthClientAddressResolver clientAddresses;

  public AuthController(AuthService authService, AuthCookieManager cookies,
      AuthClientAddressResolver clientAddresses) {
    this.authService = authService;
    this.cookies = cookies;
    this.clientAddresses = clientAddresses;
  }

  @PostMapping("/login")
  public ResponseEntity<AuthDtos.TokenResponse> login(
      @Valid @RequestBody AuthDtos.LoginRequest request, HttpServletRequest httpRequest) {
    cookies.requireAllowedOrigin(httpRequest);
    AuthService.IssuedSession session = authService.login(request, clientAddresses.resolve(httpRequest));
    return withSessionCookie(session);
  }

  @PostMapping("/refresh")
  public ResponseEntity<AuthDtos.TokenResponse> refresh(HttpServletRequest httpRequest) {
    cookies.requireAllowedOrigin(httpRequest);
    PapelUsuario app = cookies.sessionApp(httpRequest);
    AuthService.IssuedSession session =
        authService.refresh(cookies.refreshCookieValue(httpRequest, app), app);
    return withSessionCookie(session);
  }

  @PostMapping("/logout")
  public ResponseEntity<Void> logout(HttpServletRequest httpRequest) {
    cookies.requireAllowedOrigin(httpRequest);
    PapelUsuario app = cookies.sessionApp(httpRequest);
    authService.logout(cookies.refreshCookieValue(httpRequest, app));
    var response = ResponseEntity.noContent();
    if (app != null) {
      response.header(HttpHeaders.SET_COOKIE, cookies.clearCookieHeader(app));
    }
    return response.build();
  }

  @PostMapping("/password")
  public ResponseEntity<AuthDtos.TokenResponse> changePassword(
      @Valid @RequestBody AuthDtos.ChangePasswordRequest request,
      HttpServletRequest httpRequest) {
    cookies.requireAllowedOrigin(httpRequest);
    AuthService.IssuedSession session =
        authService.changePassword(SecurityUtils.currentUserId(), request,
            clientAddresses.resolve(httpRequest));
    return withSessionCookie(session);
  }

  private ResponseEntity<AuthDtos.TokenResponse> withSessionCookie(
      AuthService.IssuedSession session) {
    return ResponseEntity.ok()
        .header(HttpHeaders.SET_COOKIE, cookies.setCookieHeader(
            session.response().usuario().papel(), session.refreshPlain()))
        .header(HttpHeaders.CACHE_CONTROL, "no-store")
        .body(session.response());
  }
}
