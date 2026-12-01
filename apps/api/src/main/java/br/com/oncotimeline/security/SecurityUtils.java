package br.com.oncotimeline.security;

import br.com.oncotimeline.common.ApiException;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Atalhos para o usuário autenticado (o principal do JWT). */
public final class SecurityUtils {

  private SecurityUtils() {
  }

  public static UserPrincipal currentPrincipal() {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
      throw ApiException.naoAutenticado();
    }
    return principal;
  }

  public static UUID currentUserId() {
    return currentPrincipal().getUserId();
  }
}
