package br.com.oncotimeline.security;

import br.com.oncotimeline.domain.PapelUsuario;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/** Usuário autenticado (a partir do JWT). Sem senha: o token é a credencial. */
public class UserPrincipal implements UserDetails {

  private final UUID userId;
  private final PapelUsuario papel;
  private final UUID patientId;

  public UserPrincipal(UUID userId, PapelUsuario papel, UUID patientId) {
    this.userId = userId;
    this.papel = papel;
    this.patientId = patientId;
  }

  public UUID getUserId() {
    return userId;
  }

  public PapelUsuario getPapel() {
    return papel;
  }

  /** Presente apenas quando o papel é paciente. */
  public UUID getPatientId() {
    return patientId;
  }

  @Override
  public Collection<? extends GrantedAuthority> getAuthorities() {
    return List.of(new SimpleGrantedAuthority("ROLE_" + papel.name()));
  }

  @Override
  public String getPassword() {
    return null;
  }

  @Override
  public String getUsername() {
    return userId.toString();
  }
}
