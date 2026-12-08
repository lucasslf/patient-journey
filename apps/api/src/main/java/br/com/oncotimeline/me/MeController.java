package br.com.oncotimeline.me;

import br.com.oncotimeline.common.ApiException;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.PapelUsuario;
import br.com.oncotimeline.domain.Patient;
import br.com.oncotimeline.domain.PatientRepository;
import br.com.oncotimeline.domain.SexoPaciente;
import br.com.oncotimeline.security.SecurityUtils;
import br.com.oncotimeline.security.UserPrincipal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Perfil do usuário autenticado. O paciente nunca recebe campos clínicos
 * interpretativos por este endpoint (a cegueira do paciente é regra de
 * serialização — ver docs/openapi.yaml).
 */
@RestController
@RequestMapping("/me")
public class MeController {

  private final DoctorRepository doctorRepository;
  private final PatientRepository patientRepository;

  public MeController(DoctorRepository doctorRepository, PatientRepository patientRepository) {
    this.doctorRepository = doctorRepository;
    this.patientRepository = patientRepository;
  }

  @GetMapping
  @Transactional(readOnly = true)
  public ResponseEntity<Object> meuPerfil() {
    UserPrincipal principal = SecurityUtils.currentPrincipal();
    if (principal.getPapel() == PapelUsuario.MEDICO) {
      Doctor doctor = doctorRepository.findByUserId(principal.getUserId())
          .orElseThrow(() -> new IllegalStateException(
              "Usuário médico sem perfil: " + principal.getUserId()));
      return ResponseEntity.ok(new MedicoPerfil(
          doctor.getId(), PapelUsuario.MEDICO, doctor.getNome(), doctor.getCrm(),
          doctor.getCrmUf(), principalEmail(doctor)));
    }
    Patient patient = patientRepository.findByUserId(principal.getUserId())
        .orElseThrow(() -> new IllegalStateException(
            "Usuário paciente sem perfil: " + principal.getUserId()));
    return ResponseEntity.ok(new PacientePerfil(
        patient.getId(), PapelUsuario.PACIENTE, patient.getNome(),
        patient.getDataNascimento(), patient.getSexo(), patient.getTelefone(),
        patient.getEmail(), patient.getCidade(), patient.getDiagnosticoInformado(),
        patient.getMedicoAssistente(), patient.getServicoReferencia(),
        patient.getDischargedAt() == null
            ? new MedicoResumo(patient.getDoctor().getId(), patient.getDoctor().getNome())
            : null,
        patient.getDischargedAt() == null ? "active" : "discharged",
        patient.getDischargedAt()));
  }

  private static String principalEmail(Doctor doctor) {
    return doctor.getUser().getEmail();
  }

  public record MedicoPerfil(
      UUID id, PapelUsuario papel, String nome, String crm, String crmUf, String email) {
  }

  public record PacientePerfil(
      UUID id,
      PapelUsuario papel,
      String nome,
      LocalDate dataNascimento,
      SexoPaciente sexo,
      String telefone,
      String email,
      String cidade,
      String diagnosticoInformado,
      String medicoAssistente,
      String servicoReferencia,
      MedicoResumo medico,
      String doctorLinkStatus,
      Instant dischargedAt) {
  }

  public record MedicoResumo(UUID id, String nome) {
  }
}
