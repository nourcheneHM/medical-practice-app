package com.cabinet.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.cabinet.common.security.JwtTokenService;
import com.cabinet.common.security.Role;
import com.cabinet.doctor.domain.DoctorPatientAssignment;
import com.cabinet.doctor.domain.DoctorPatientAssignmentRepository;
import com.cabinet.doctor.service.DoctorService;
import com.cabinet.patient.domain.Patient;
import com.cabinet.patient.domain.PatientRepository;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Base class of the Phase 1+ API integration tests: real PostgreSQL, the full Spring context with the
 * {@link TestBeans} doubles, and a MockMvc with the security filter chain. Fixtures use unique e-mails, so tests
 * do not depend on each other or on ordering.
 */
@SpringBootTest
@Import(TestBeans.class)
public abstract class IntegrationTest extends PostgresContainerSupport {

    /** Satisfies the password policy. */
    protected static final String PASSWORD = "Correct-horse-42";

    @Autowired
    protected WebApplicationContext context;
    @Autowired
    protected UserAccountRepository users;
    @Autowired
    protected PasswordEncoder encoder;
    @Autowired
    protected JwtTokenService tokens;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected RecordingEmailSender mail;
    @Autowired
    protected MutableClock clock;
    @Autowired
    protected StubPhoneVerificationProvider phoneProvider;
    @Autowired
    protected DoctorService doctorService;
    @Autowired
    protected PatientRepository patientRepository;
    @Autowired
    protected DoctorPatientAssignmentRepository assignmentRepository;

    protected MockMvc mvc;

    @BeforeEach
    void setUpIntegrationTest() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        clock.reset();
        phoneProvider.reset();
        mail.setFailing(false);
        mail.setDelay(java.time.Duration.ZERO);
    }

    // ------------------------------------------------------------------ fixtures

    protected static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 12) + "@test.local";
    }

    /** An active, verified account with {@link #PASSWORD}. */
    protected UserAccount activeUser(Role role) {
        UserAccount user = UserAccount.create(uniqueEmail(role.name().toLowerCase()), encoder.encode(PASSWORD), role,
                "Prénom", "Nom");
        user.markEmailVerified();
        return users.saveAndFlush(user);
    }

    /** An active, verified DOCTOR with a doctor profile. */
    protected UserAccount doctor() {
        UserAccount user = activeUser(Role.DOCTOR);
        doctorService.ensureProfile(user.getId(), null);
        return user;
    }

    /** A profile created directly (as a secretary would), optionally with an e-mail. */
    protected Patient patientProfile(String firstName, String lastName, LocalDate birthDate, String email) {
        Patient patient = Patient.create(firstName, lastName, birthDate, null);
        patient.setEmail(email);
        return patientRepository.saveAndFlush(patient);
    }

    protected Patient patientProfile() {
        return patientProfile("Prénom", uniqueName("Nom"), LocalDate.of(1985, 3, 14), null);
    }

    /** A unique name made of letters only (valid for the name rules): prefix + 10 letters. */
    protected static String uniqueName(String prefix) {
        StringBuilder sb = new StringBuilder(prefix);
        for (char c : UUID.randomUUID().toString().replace("-", "").substring(0, 10).toCharArray()) {
            sb.append((char) ('a' + Character.digit(c, 16)));
        }
        return sb.toString();
    }

    /** An active assignment created directly (as an admin would). */
    protected DoctorPatientAssignment assign(UserAccount doctor, Patient patient) {
        return assignmentRepository.saveAndFlush(
                new DoctorPatientAssignment(doctor.getId(), patient.getId(), doctor.getId(), clock.instant()));
    }

    protected UserAccount reload(UserAccount user) {
        return users.findById(user.getId()).orElseThrow();
    }

    /** A token for the user's current version (as login would issue). */
    protected String bearer(UserAccount user) {
        UserAccount current = reload(user);
        return "Bearer " + tokens.issue(current.getId(), current.getRole(), current.getTokenVersion()).value();
    }

    protected MockHttpServletRequestBuilder authed(MockHttpServletRequestBuilder request, String bearer) {
        return request.header(HttpHeaders.AUTHORIZATION, bearer);
    }

    protected static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    protected MvcResult login(String email, String password) throws Exception {
        return mvc.perform(json(post("/api/v1/auth/login"), Json.of("email", email, "password", password)))
                .andReturn();
    }

    /** Logs in and returns "Bearer &lt;token&gt;" (fails if login is not 200). */
    protected String loginBearer(String email, String password) throws Exception {
        MvcResult result = login(email, password);
        if (result.getResponse().getStatus() != 200) {
            throw new AssertionError("Login failed: " + result.getResponse().getStatus() + " "
                    + result.getResponse().getContentAsString());
        }
        return "Bearer " + read(result, "$.accessToken");
    }

    protected static <T> T read(MvcResult result, String path) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), path);
    }
}
