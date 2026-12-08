package br.com.oncotimeline.rehearsal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import br.com.oncotimeline.documents.Document;
import br.com.oncotimeline.documents.DocumentRepository;
import br.com.oncotimeline.documents.DocumentStatus;
import br.com.oncotimeline.documents.DocumentStorage;
import br.com.oncotimeline.documents.ExtractionQueue;
import br.com.oncotimeline.documents.LabResult;
import br.com.oncotimeline.documents.LabResultRepository;
import br.com.oncotimeline.domain.Doctor;
import br.com.oncotimeline.domain.DoctorRepository;
import br.com.oncotimeline.domain.PapelUsuario;
import br.com.oncotimeline.domain.User;
import br.com.oncotimeline.domain.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Synthetic pilot rehearsal against the real API + PostgreSQL (CI service),
 * with only object storage and the extraction queue faked. No staging users,
 * no real PHI: every name/value below is invented for this test and the
 * uploaded fixture is {@code fixtures/synthetic-exam.txt}.
 *
 * <p>Journey: doctor invite -> patient cadastro/consent -> cookie login ->
 * upload -> stubbed extraction -> patient confirm -> event/timeline ->
 * doctor review + critical alert -> report PDF/PNG -> export ->
 * revoke/re-consent -> discharge/relink -> password change. Patient-facing
 * payloads are asserted free of doctor-only material throughout.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "app.auth.allowed-origins=http://localhost:3000",
    "app.auth.cookie-secure=false",
    "app.public-url=http://localhost:3000",
    "app.documents.bucket=synthetic-test-bucket",
    "app.documents.queue-url=https://example.invalid/synthetic-queue"
})
class PilotRehearsalE2ETest {

  private static final String ORIGIN = "http://localhost:3000";
  private static final String DOCTOR_ONLY_MARKER = "SYNTHETIC_DOCTOR_ONLY_INTERPRETATION";
  private static final String VALIDATED_MARKER = "SYNTHETIC_VALIDATED_DIAGNOSIS";
  private static final String TREATMENT_MARKER = "SYNTHETIC_CURRENT_TREATMENT";

  @Autowired
  private MockMvc mvc;
  @Autowired
  private ObjectMapper objectMapper;
  @Autowired
  private UserRepository userRepository;
  @Autowired
  private DoctorRepository doctorRepository;
  @Autowired
  private DocumentRepository documentRepository;
  @Autowired
  private LabResultRepository labResultRepository;
  @Autowired
  private PasswordEncoder passwordEncoder;

  @MockitoBean
  private DocumentStorage documentStorage;
  @MockitoBean
  private ExtractionQueue extractionQueue;

  private byte[] fixture;

  @BeforeEach
  void setUp() throws Exception {
    fixture = getClass().getResourceAsStream("/fixtures/synthetic-exam.txt").readAllBytes();
    String text = new String(fixture, StandardCharsets.UTF_8);
    assertTrue(text.contains("SINTETICO"), "fixture must stay clearly synthetic");
    when(documentStorage.createUploadUrl(anyString(), anyString(), anyLong()))
        .thenReturn(new DocumentStorage.PresignedUpload(
            "https://example.invalid/upload", Instant.now().plusSeconds(600), Map.of()));
    when(documentStorage.head(anyString())).thenReturn(Optional.of(
        new DocumentStorage.StoredObject(
            fixture.length, "application/pdf", "synthetic-etag", "synthetic-version")));
    when(documentStorage.createDownloadUrl(anyString(), anyString(), anyString(), anyString()))
        .thenReturn(new DocumentStorage.PresignedDownload(
            "https://example.invalid/download", Instant.now().plusSeconds(300)));
  }

  @Test
  void syntheticPilotJourneyEndToEnd() throws Exception {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    String doctorEmail = "rehearsal.doctor." + suffix + "@example.invalid";
    String patientEmail = "rehearsal.patient." + suffix + "@example.invalid";
    String doctorPassword = "synthetic-doctor-password-1";
    String patientPassword = "synthetic-patient-password-1";
    seedDoctor(doctorEmail, doctorPassword);

    Session doctor = login(doctorEmail, doctorPassword, "medico");
    assertTrue(doctor.cookieHeader().contains("HttpOnly"));
    assertTrue(doctor.cookieHeader().contains("SameSite=Strict"));
    assertFalse(doctor.body().contains("refreshToken"),
        "refresh token must never be in JSON");

    // Invite -> cadastro with the current consent term.
    JsonNode invite = json(call(post("/api/invites"), doctor, 201));
    String link = invite.get("link").asText();
    String inviteToken = link.substring(link.indexOf("token=") + "token=".length());
    JsonNode term = json(call(get("/api/termos/consentimento/atual"), null, 200));
    String cadastro = """
        {"nome":"Paciente Sintetico Ensaio","dataNascimento":"1980-01-15",
         "sexo":"outro","telefone":"+55 11 90000-0000","email":"%s",
         "cidade":"Cidade Sintetica","diagnosticoInformado":"informado sintetico",
         "medicoAssistente":"Medico Sintetico","servicoReferencia":"Servico Sintetico",
         "senha":"%s","consentimento":{"versaoTermo":"%s","textoHash":"%s","aceito":true}}
        """.formatted(patientEmail, patientPassword,
            term.get("versao").asText(), term.get("hash").asText());
    JsonNode registered = json(call(
        post("/api/cadastro").param("token", inviteToken)
            .contentType(MediaType.APPLICATION_JSON).content(cadastro), null, 201));
    UUID patientId = UUID.fromString(registered.get("id").asText());

    Session patient = login(patientEmail, patientPassword, "paciente");
    // Cookie refresh rotates and returns a fresh access token.
    MvcResult refreshed = call(post("/api/auth/refresh")
        .header(HttpHeaders.ORIGIN, ORIGIN)
        .header("X-Session-App", "paciente")
        .cookie(patient.cookie()), null, 200);
    patient = sessionFrom(refreshed, "oncotimeline_refresh_paciente");

    // Upload the synthetic fixture; storage/queue are fakes.
    String uploadRequest = """
        {"filename":"synthetic-exam.pdf","contentType":"application/pdf",
         "sizeBytes":%d,"title":"Hemograma sintetico","category":"laboratory",
         "documentDate":"2026-04-18"}
        """.formatted(fixture.length);
    JsonNode upload = json(call(post("/api/documents/uploads")
        .contentType(MediaType.APPLICATION_JSON).content(uploadRequest), patient, 201));
    UUID documentId = UUID.fromString(upload.get("document").get("id").asText());
    call(post("/api/documents/" + documentId + "/complete-upload"), patient, 200);
    verify(extractionQueue).enqueue(documentId);

    stubExtraction(documentId);

    String patientDoc = call(get("/api/documents/" + documentId), patient, 200)
        .getResponse().getContentAsString();
    assertPatientBlind(patientDoc);

    // Light validation: patient confirms objective data + labs.
    String confirm = """
        {"title":"Hemograma sintetico","category":"laboratory",
         "documentDate":"2026-04-18",
         "objectiveData":{"examName":"Hemograma sintetico"},
         "labResults":[{"parameterCode":"neutrophils","parameterName":"Segmentados",
           "value":"850","unit":"/µL","resultDate":"2026-04-18"}]}
        """;
    String confirmed = call(post("/api/documents/" + documentId + "/confirm-extraction")
        .contentType(MediaType.APPLICATION_JSON).content(confirm), patient, 200)
        .getResponse().getContentAsString();
    assertPatientBlind(confirmed);

    // Manual event + shared timeline.
    call(post("/api/events").contentType(MediaType.APPLICATION_JSON).content("""
        {"eventType":"lab_exam","eventDate":"2026-04-18","title":"Exame sintetico"}
        """), patient, 201);
    String timeline = call(get("/api/timeline"), patient, 200)
        .getResponse().getContentAsString();
    assertTrue(timeline.contains("Hemograma sintetico"));
    assertPatientBlind(timeline);

    // Doctor sees the critical badge count and the alert; patient never does.
    JsonNode patients = json(call(get("/api/doctor/patients"), doctor, 200));
    assertEquals(1, patients.get("patients").get(0).get("activeAlertCount").asLong());
    JsonNode alerts = json(call(
        get("/api/doctor/patients/" + patientId + "/alerts"), doctor, 200));
    assertEquals(1, alerts.get("activeCount").asLong());
    assertEquals("neutrophils",
        alerts.get("alerts").get(0).get("parameterCode").asText());

    call(patch("/api/doctor/patients/" + patientId + "/clinical-profile")
        .contentType(MediaType.APPLICATION_JSON).content("""
            {"validatedDiagnosis":"%s","currentTreatment":"%s"}
            """.formatted(VALIDATED_MARKER, TREATMENT_MARKER)), doctor, 200);
    call(post("/api/doctor/documents/" + documentId + "/validate")
        .contentType(MediaType.APPLICATION_JSON).content("""
            {"doctorOnlyData":{"interpretation":"%s"},
             "relevant":true,"includeInReport":true}
            """.formatted(DOCTOR_ONLY_MARKER)), doctor, 200);

    // Report draft + exports (doctor-only).
    JsonNode report = json(call(post("/api/doctor/patients/" + patientId + "/reports")
        .contentType(MediaType.APPLICATION_JSON).content("{}"), doctor, 201));
    UUID reportId = UUID.fromString(report.get("id").asText());
    byte[] pdf = call(get("/api/doctor/reports/" + reportId + "/export.pdf"), doctor, 200)
        .getResponse().getContentAsByteArray();
    assertTrue(new String(pdf, 0, 4, StandardCharsets.US_ASCII).equals("%PDF"));
    byte[] png = call(get("/api/doctor/reports/" + reportId + "/timeline.png"), doctor, 200)
        .getResponse().getContentAsByteArray();
    assertTrue(png.length > 8 && (png[1] & 0xFF) == 'P' && (png[2] & 0xFF) == 'N');

    // Patient export stays blind even after doctor review/report exist.
    String export = call(get("/api/me/dados"), patient, 200)
        .getResponse().getContentAsString();
    assertTrue(export.contains("Hemograma sintetico"));
    assertPatientBlind(export);
    assertPatientBlind(call(get("/api/me"), patient, 200)
        .getResponse().getContentAsString());

    // Revoke: doctor clinical access ends, patient export still works.
    call(post("/api/me/revogar-consentimento"), patient, 200);
    int blocked = call(get("/api/doctor/patients/" + patientId), doctor, -1)
        .getResponse().getStatus();
    assertTrue(blocked == 403 || blocked == 404, "doctor blocked after revoke: " + blocked);
    call(get("/api/me/dados"), patient, 200);

    // Re-consent restores doctor access.
    call(post("/api/me/consentimento").contentType(MediaType.APPLICATION_JSON).content("""
        {"versaoTermo":"%s","textoHash":"%s","aceito":true}
        """.formatted(term.get("versao").asText(), term.get("hash").asText())), patient, 200);
    call(get("/api/doctor/patients/" + patientId), doctor, 200);

    // Discharge frees the slot and ends access; relink restores it.
    call(post("/api/doctor/patients/" + patientId + "/discharge")
        .contentType(MediaType.APPLICATION_JSON).content("{\"confirm\":true}"), doctor, 200);
    int discharged = call(get("/api/doctor/patients/" + patientId), doctor, -1)
        .getResponse().getStatus();
    assertTrue(discharged == 403 || discharged == 404);
    call(post("/api/doctor/patients/" + patientId + "/relink")
        .contentType(MediaType.APPLICATION_JSON).content("{\"confirm\":true}"), doctor, 200);
    call(get("/api/doctor/patients/" + patientId), doctor, 200);

    // Password change revokes other sessions; new password logs in.
    String newPassword = "synthetic-patient-password-2";
    MvcResult changed = call(post("/api/auth/password")
        .header(HttpHeaders.ORIGIN, ORIGIN)
        .contentType(MediaType.APPLICATION_JSON).content("""
            {"senhaAtual":"%s","novaSenha":"%s","confirmacaoNovaSenha":"%s"}
            """.formatted(patientPassword, newPassword, newPassword)), patient, 200);
    assertNotNull(changed.getResponse().getHeader(HttpHeaders.SET_COOKIE));
    login(patientEmail, newPassword, "paciente");
  }

  private void stubExtraction(UUID documentId) {
    Document document = documentRepository.findById(documentId).orElseThrow();
    document.setStatus(DocumentStatus.EXTRACTED);
    document.setExtractedAt(Instant.now());
    document.setObjectiveData("{\"examName\":\"Hemograma sintetico\"}");
    document.setDoctorOnlyData(
        "{\"interpretation\":\"" + DOCTOR_ONLY_MARKER + "\"}");
    documentRepository.saveAndFlush(document);
    LabResult result = new LabResult();
    result.setDocument(document);
    result.setPatient(document.getPatient());
    result.setParameterCode("neutrophils");
    result.setParameterName("Segmentados");
    result.setValueNumeric(new BigDecimal("850"));
    result.setUnit("/µL");
    result.setResultDate(LocalDate.of(2026, 4, 18));
    labResultRepository.saveAndFlush(result);
  }

  private void seedDoctor(String email, String password) {
    User user = new User();
    user.setEmail(email);
    user.setSenhaHash(passwordEncoder.encode(password));
    user.setPapel(PapelUsuario.MEDICO);
    user.setAtivo(true);
    userRepository.saveAndFlush(user);
    Doctor doctor = new Doctor();
    doctor.setUser(user);
    doctor.setNome("Medico Sintetico Ensaio");
    doctor.setCrm("000000");
    doctor.setCrmUf("SP");
    doctorRepository.saveAndFlush(doctor);
  }

  private Session login(String email, String password, String app) throws Exception {
    MvcResult result = call(post("/api/auth/login")
        .header(HttpHeaders.ORIGIN, ORIGIN)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"email\":\"%s\",\"senha\":\"%s\"}".formatted(email, password)),
        null, 200);
    return sessionFrom(result,
        "medico".equals(app)
            ? "oncotimeline_refresh_medico" : "oncotimeline_refresh_paciente");
  }

  private Session sessionFrom(MvcResult result, String cookieName) throws Exception {
    String body = result.getResponse().getContentAsString();
    String accessToken = objectMapper.readTree(body).get("accessToken").asText();
    String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
    assertNotNull(setCookie, "login/refresh must set the refresh cookie");
    String pair = setCookie.split(";", 2)[0];
    String value = pair.substring(pair.indexOf('=') + 1);
    return new Session(accessToken, new Cookie(cookieName, value), setCookie, body);
  }

  private MvcResult call(MockHttpServletRequestBuilder builder, Session session,
      int expectedStatus) throws Exception {
    builder.contextPath("/api");
    if (session != null) {
      builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken());
    }
    MvcResult result = mvc.perform(builder).andReturn();
    if (expectedStatus > 0) {
      assertEquals(expectedStatus, result.getResponse().getStatus(),
          () -> "body: " + safeBody(result));
    }
    return result;
  }

  private String safeBody(MvcResult result) {
    try {
      return result.getResponse().getContentAsString();
    } catch (Exception e) {
      return "<unreadable>";
    }
  }

  private JsonNode json(MvcResult result) throws Exception {
    return objectMapper.readTree(result.getResponse().getContentAsString());
  }

  private void assertPatientBlind(String payload) {
    for (String forbidden : new String[] {
        DOCTOR_ONLY_MARKER, VALIDATED_MARKER, TREATMENT_MARKER,
        "doctorOnlyData", "validatedDiagnosis", "currentTreatment",
        "includeInReport", "activeAlertCount", "interpretation"}) {
      assertFalse(payload.contains(forbidden),
          "patient payload leaked " + forbidden);
    }
  }

  private record Session(String accessToken, Cookie cookie, String cookieHeader,
      String body) {
  }
}
