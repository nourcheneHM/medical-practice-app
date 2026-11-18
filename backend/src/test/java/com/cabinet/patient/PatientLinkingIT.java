package com.cabinet.patient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.IntegrationTest;
import com.cabinet.support.Json;
import com.cabinet.support.RecordingEmailSender;
import com.cabinet.user.domain.UserAccount;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** Account ↔ profile linking (approved plan §3–§4). */
class PatientLinkingIT extends IntegrationTest {

    private static final LocalDate BIRTH = LocalDate.of(1992, 4, 21);

    /** Registers through the API and verifies the e-mail (which triggers automatic linking); returns the account. */
    private UserAccount registerAndVerify(String email, String firstName, String lastName, LocalDate birthDate)
            throws Exception {
        mvc.perform(json(post("/api/v1/auth/register"), Json.of("email", email, "password", PASSWORD,
                        "firstName", firstName, "lastName", lastName, "birthDate", birthDate.toString(),
                        "phone", "+21655500011", "consent", true)))
                .andExpect(status().isAccepted());
        String token = RecordingEmailSender.tokenOf(mail.awaitFirst(email));
        mvc.perform(json(post("/api/v1/auth/verify-email"), Json.of("token", token)))
                .andExpect(status().isNoContent());
        return users.findByEmail(email.toLowerCase()).orElseThrow();
    }

    private MvcResult myFile(UserAccount account) throws Exception {
        return mvc.perform(authed(get("/api/v1/patients/me"), bearer(account))).andReturn();
    }

    private Integer openRequests(UserAccount account) {
        return jdbc.queryForObject(
                "select count(*) from patient_link_request where user_id = ? and resolved_at is null",
                Integer.class, account.getId());
    }

    // ---------------------------------------------------------------- automatic outcomes

    @Test
    void withoutAnyCandidateANewProfileIsCreatedFromTheRegistration() throws Exception {
        String last = uniqueName("Nouveau");
        UserAccount account = registerAndVerify(uniqueEmail("new"), "Amira", last, BIRTH);

        Patient profile = patientRepository.findByUserId(account.getId()).orElseThrow();
        assertThat(profile.getLastName()).isEqualTo(last);
        assertThat(profile.getBirthDate()).isEqualTo(BIRTH);
        assertThat(profile.getEmail()).isEqualTo(account.getEmail());
        assertThat(profile.getPhone()).isEqualTo("+21655500011");
        assertThat(profile.getFileNumber()).startsWith("P-");
        mvc.perform(authed(get("/api/v1/patients/me"), bearer(account)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileNumber").value(profile.getFileNumber()));
    }

    @Test
    void aReliableMatchIsLinkedAutomaticallyIgnoringAccentsCaseAndSpaces() throws Exception {
        String email = uniqueEmail("match");
        String last = uniqueName("Bensalah");
        Patient existing = patientProfile("Bén", last, BIRTH, email);

        UserAccount account = registerAndVerify(email, "  BEN ", last.toUpperCase(), BIRTH);

        assertThat(patientRepository.findById(existing.getId()).orElseThrow().getUserId()).isEqualTo(account.getId());
        assertThat(openRequests(account)).isZero();
    }

    @Test
    void partialMatchesGoToTheAdminQueue() throws Exception {
        // Same e-mail, different birth date.
        String emailA = uniqueEmail("partial-a");
        patientProfile("Sami", uniqueName("Trabelsi"), BIRTH.minusDays(1), emailA);
        UserAccount a = registerAndVerify(emailA, "Sami", uniqueName("Autre"), BIRTH);

        // Same names and birth date, no e-mail on the profile.
        String last = uniqueName("Gharbi");
        patientProfile("Ines", last, BIRTH, null);
        UserAccount b = registerAndVerify(uniqueEmail("partial-b"), "Ines", last, BIRTH);

        // A full match that is already linked to another account.
        String emailC = uniqueEmail("partial-c");
        String lastC = uniqueName("Jaziri");
        Patient taken = patientProfile("Omar", lastC, BIRTH, emailC);
        taken.linkTo(activeUser(Role.PATIENT).getId());
        patientRepository.saveAndFlush(taken);
        UserAccount c = registerAndVerify(emailC, "Omar", lastC, BIRTH);

        for (UserAccount pending : new UserAccount[] {a, b, c}) {
            assertThat(patientRepository.findByUserId(pending.getId())).isEmpty();
            assertThat(openRequests(pending)).isEqualTo(1);
            mvc.perform(authed(get("/api/v1/patients/me"), bearer(pending)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PATIENT_PROFILE_PENDING"));
            // Account features keep working.
            mvc.perform(authed(get("/api/v1/users/me"), bearer(pending))).andExpect(status().isOk());
            mvc.perform(json(authed(put("/api/v1/users/me"), bearer(pending)),
                    Json.of("firstName", "Prénom", "lastName", "Nom", "phone", null))).andExpect(status().isOk());
        }
    }

    @Test
    void twoProfilesWithTheSameIdentityAreAmbiguous() throws Exception {
        String email = uniqueEmail("twins");
        String last = uniqueName("Homonyme");
        patientProfile("Rania", last, BIRTH, email);
        patientProfile("Rania", last, BIRTH, null);

        UserAccount account = registerAndVerify(email, "Rania", last, BIRTH);
        assertThat(openRequests(account)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- missing birth date

    @Test
    void anAccountWithoutBirthDateIsNeverLinkedOrGivenAProfileAutomatically() throws Exception {
        UserAccount legacy = activeUser(Role.PATIENT);   // created directly: no registration birth date
        assertThat(legacy.getRegistrationBirthDate()).isNull();
        long profilesBefore = patientRepository.count();

        mvc.perform(authed(get("/api/v1/patients/me"), bearer(legacy)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_PROFILE_PENDING"));
        assertThat(patientRepository.count()).isEqualTo(profilesBefore);
        assertThat(jdbc.queryForObject("select reason from patient_link_request where user_id = ?", String.class,
                legacy.getId())).isEqualTo("MISSING_BIRTH_DATE");

        String admin = bearer(activeUser(Role.ADMIN));
        mvc.perform(authed(post("/api/v1/patient-links/" + legacy.getId() + "/create-profile"), admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_BIRTH_DATE_MISSING"));

        // The documented path: a secretary creates the profile, then the admin links it.
        Patient created = patientProfile(legacy.getFirstName(), legacy.getLastName(), BIRTH, null);
        mvc.perform(json(authed(post("/api/v1/patient-links/" + legacy.getId() + "/link"), admin),
                        Json.of("patientId", created.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.linked").value(true));
        assertThat(myFile(legacy).getResponse().getStatus()).isEqualTo(200);
    }

    // ---------------------------------------------------------------- admin queue

    @Test
    void adminQueueShowsMinimalDataAndResolvesByLinking() throws Exception {
        String email = uniqueEmail("queue");
        String last = uniqueName("Queue");
        Patient candidate = patientProfile("Yasmine", last, BIRTH.minusYears(1), email);
        UserAccount account = registerAndVerify(email, "Yasmine", last, BIRTH);
        String admin = bearer(activeUser(Role.ADMIN));

        MvcResult queue = mvc.perform(authed(get("/api/v1/patient-links").param("size", "100"), admin))
                .andExpect(status().isOk()).andReturn();
        List<Map<String, Object>> items = read(queue, "$.content[?(@.account.userId == '" + account.getId() + "')]");
        assertThat(items).hasSize(1);
        Map<String, Object> item = items.getFirst();
        assertThat(item.get("reason")).isEqualTo("AMBIGUOUS_MATCH");
        @SuppressWarnings("unchecked")
        Map<String, Object> acc = (Map<String, Object>) item.get("account");
        assertThat(acc.keySet()).containsExactlyInAnyOrder("userId", "firstName", "lastName", "birthDate",
                "maskedEmail");
        assertThat((String) acc.get("maskedEmail")).matches("q\\*\\*\\*@test\\.local");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) item.get("candidates");
        assertThat(candidates).extracting(c -> c.get("id")).contains(candidate.getId().toString());
        assertThat(candidates.getFirst().keySet()).containsExactlyInAnyOrder("id", "fileNumber", "firstName",
                "lastName", "birthDate", "maskedEmail", "active", "linked");

        mvc.perform(json(authed(post("/api/v1/patient-links/" + account.getId() + "/link"), admin),
                        Json.of("patientId", candidate.getId().toString())))
                .andExpect(status().isOk());
        assertThat(openRequests(account)).isZero();
        assertThat(myFile(account).getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where action = 'LINK' and target_id = ?",
                Integer.class, candidate.getId())).isEqualTo(1);

        // Already resolved: no open request any more.
        mvc.perform(json(authed(post("/api/v1/patient-links/" + account.getId() + "/link"), admin),
                Json.of("patientId", candidate.getId().toString()))).andExpect(status().isNotFound());
    }

    @Test
    void adminCannotLinkToAnAlreadyLinkedProfileButCanCreateANewOne() throws Exception {
        String email = uniqueEmail("create");
        String last = uniqueName("Creation");
        patientProfile("Walid", last, BIRTH.plusDays(3), email);
        UserAccount account = registerAndVerify(email, "Walid", last, BIRTH);
        Patient linkedElsewhere = patientProfile("Autre", uniqueName("Patient"), BIRTH, null);
        linkedElsewhere.linkTo(activeUser(Role.PATIENT).getId());
        patientRepository.saveAndFlush(linkedElsewhere);
        String admin = bearer(activeUser(Role.ADMIN));

        mvc.perform(json(authed(post("/api/v1/patient-links/" + account.getId() + "/link"), admin),
                        Json.of("patientId", linkedElsewhere.getId().toString())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_ALREADY_LINKED"));

        mvc.perform(authed(post("/api/v1/patient-links/" + account.getId() + "/create-profile"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.birthDate").value(BIRTH.toString()))
                .andExpect(jsonPath("$.linked").value(true));
        assertThat(patientRepository.findByUserId(account.getId())).isPresent();
    }

    @Test
    void theLinkQueueIsAdminOnly() throws Exception {
        for (Role role : new Role[] {Role.PATIENT, Role.DOCTOR, Role.SECRETARY}) {
            mvc.perform(authed(get("/api/v1/patient-links"), bearer(activeUser(role))))
                    .andExpect(status().isForbidden());
        }
    }

    // ---------------------------------------------------------------- lazy linking and concurrency

    @Test
    void accountsVerifiedBeforePhase2AreLinkedLazilyAndOnlyOnce() throws Exception {
        UserAccount account = UserAccount.registerPatient(uniqueEmail("lazy"), encoder.encode(PASSWORD), "Lina",
                uniqueName("Lazy"), BIRTH, null);
        account.markEmailVerified();
        UserAccount saved = users.saveAndFlush(account);
        String session = bearer(saved);

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return mvc.perform(authed(get("/api/v1/patients/me"), session)).andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        for (Future<Integer> f : results) {
            assertThat(f.get()).isEqualTo(200);
        }
        pool.shutdown();

        assertThat(jdbc.queryForObject("select count(*) from patient where user_id = ?", Integer.class, saved.getId()))
                .isEqualTo(1);
    }
}
