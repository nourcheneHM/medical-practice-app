package com.cabinet.patient.service;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.Role;
import com.cabinet.common.validation.NameMatching;
import com.cabinet.patient.domain.Patient;
import com.cabinet.patient.domain.PatientLinkRequest;
import com.cabinet.patient.domain.PatientLinkRequest.Reason;
import com.cabinet.patient.domain.PatientLinkRequest.Resolution;
import com.cabinet.patient.domain.PatientLinkRequestRepository;
import com.cabinet.patient.domain.PatientRepository;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Links a PATIENT account to its administrative profile (approved plan §3–§4).
 * <ul>
 *   <li>Automatic only when reliable: verified e-mail, a birth date, and exactly one unlinked active profile with the
 *       same e-mail, birth date and names, and no other candidate. With no candidate at all, a profile is created
 *       from the registration data.</li>
 *   <li>Anything else, or a missing birth date: an open request in the admin queue (no automatic action).</li>
 * </ul>
 * The account row is locked while linking, so concurrent attempts for one account serialise; the unique
 * {@code patient.user_id} and the candidate row lock prevent two accounts from taking the same profile.
 */
@Service
public class PatientLinkingService {

    public enum Outcome { LINKED, PENDING, NOT_APPLICABLE }

    private static final Logger log = LoggerFactory.getLogger(PatientLinkingService.class);
    private static final int MAX_CANDIDATES = 20;

    private final UserAccountRepository users;
    private final PatientRepository patients;
    private final PatientLinkRequestRepository requests;
    private final PatientService patientService;
    private final AuditService audit;
    private final Clock clock;

    public PatientLinkingService(UserAccountRepository users, PatientRepository patients,
                                 PatientLinkRequestRepository requests, PatientService patientService,
                                 AuditService audit, Clock clock) {
        this.users = users;
        this.patients = patients;
        this.requests = requests;
        this.patientService = patientService;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- automatic linking

    /** Always in its own transaction: it is called after another transaction committed (e-mail verification). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Outcome attemptLink(UUID userId) {
        UserAccount user = users.findByIdForUpdate(userId).orElse(null);
        if (user == null || user.getRole() != Role.PATIENT || !user.isEmailVerified()) {
            return Outcome.NOT_APPLICABLE;
        }
        if (patients.findByUserId(userId).isPresent()) {
            return Outcome.LINKED;
        }
        if (requests.findByUserIdAndResolvedAtIsNull(userId).isPresent()) {
            return Outcome.PENDING;
        }
        if (user.getRegistrationBirthDate() == null) {
            return openRequest(userId, Reason.MISSING_BIRTH_DATE);
        }

        Map<UUID, Patient> candidates = candidates(user);
        if (candidates.isEmpty()) {
            Patient created = patients.saveAndFlush(profileFrom(user, userId));
            log.info("Patient account {} linked to a new profile {}", userId, created.getFileNumber());
            return Outcome.LINKED;
        }
        if (candidates.size() == 1) {
            Patient only = candidates.values().iterator().next();
            if (fullMatch(only, user)) {
                Patient locked = patients.findByIdForUpdate(only.getId()).orElseThrow();
                if (!locked.isLinked() && locked.isActive()) {
                    locked.linkTo(userId);
                    patients.flush();
                    log.info("Patient account {} linked automatically to profile {}", userId, locked.getFileNumber());
                    return Outcome.LINKED;
                }
            }
        }
        return openRequest(userId, Reason.AMBIGUOUS_MATCH);
    }

    /** Profiles sharing the account's e-mail, or its names + birth date. */
    private Map<UUID, Patient> candidates(UserAccount user) {
        Map<UUID, Patient> found = new LinkedHashMap<>();
        patients.findByEmail(user.getEmail()).forEach(p -> found.put(p.getId(), p));
        patientService.findSameIdentity(user.getFirstName(), user.getLastName(), user.getRegistrationBirthDate())
                .forEach(p -> found.put(p.getId(), p));
        return found;
    }

    private static boolean fullMatch(Patient p, UserAccount user) {
        return user.getEmail().equals(p.getEmail())
                && user.getRegistrationBirthDate().equals(p.getBirthDate())
                && NameMatching.same(p.getFirstName(), user.getFirstName())
                && NameMatching.same(p.getLastName(), user.getLastName());
    }

    private Outcome openRequest(UUID userId, Reason reason) {
        requests.saveAndFlush(new PatientLinkRequest(userId, reason, clock.instant()));
        log.info("Patient account {} waits for manual linking ({})", userId, reason);
        return Outcome.PENDING;
    }

    private static Patient profileFrom(UserAccount user, UUID createdBy) {
        Patient patient = Patient.create(user.getFirstName(), user.getLastName(), user.getRegistrationBirthDate(),
                createdBy);
        patient.setEmail(user.getEmail());
        patient.setContact(user.getPhone(), null, null, null);
        patient.linkTo(user.getId());
        return patient;
    }

    // ---------------------------------------------------------------- admin queue

    public record PendingLink(PatientLinkRequest request, UserAccount account, List<Patient> candidates) {
    }

    @Transactional(readOnly = true)
    public Page<PendingLink> pending(int page, int size) {
        return requests.findByResolvedAtIsNullOrderByCreatedAtAsc(PageRequest.of(page, size)).map(request -> {
            UserAccount account = users.findById(request.getUserId()).orElseThrow();
            return new PendingLink(request, account, adminCandidates(account));
        });
    }

    /** For the admin: e-mail matches, plus same names (with the same birth date when it is known). */
    private List<Patient> adminCandidates(UserAccount account) {
        Map<UUID, Patient> found = new LinkedHashMap<>();
        patients.findByEmail(account.getEmail()).forEach(p -> found.put(p.getId(), p));
        if (account.getRegistrationBirthDate() != null) {
            patientService.findSameIdentity(account.getFirstName(), account.getLastName(),
                    account.getRegistrationBirthDate()).forEach(p -> found.put(p.getId(), p));
        } else {
            patients.findByNamesIgnoreCase(account.getFirstName(), account.getLastName())
                    .forEach(p -> found.put(p.getId(), p));
        }
        return found.values().stream().limit(MAX_CANDIDATES).toList();
    }

    /** Admin: link the pending account to an existing, unlinked, active profile. */
    @Transactional
    public Patient link(UUID userId, UUID patientId) {
        PatientLinkRequest request = openRequestOf(userId);
        Patient patient = patients.findByIdForUpdate(patientId).orElseThrow(() -> ApiException.notFound("Patient"));
        if (patient.isLinked()) {
            throw ApiException.conflict(ErrorCode.PATIENT_ALREADY_LINKED,
                    "This patient profile is already linked to an account.");
        }
        if (!patient.isActive()) {
            throw ApiException.conflict(ErrorCode.CONFLICT, "This patient profile is archived.");
        }
        patient.linkTo(userId);
        patient.touchedBy(CurrentUser.require().id());
        patients.flush();
        resolve(request, Resolution.LINKED, patient.getId());
        return patient;
    }

    /** Admin: create a new profile from the pending account's registration data (birth date required). */
    @Transactional
    public Patient createProfile(UUID userId, boolean confirmDuplicate) {
        PatientLinkRequest request = openRequestOf(userId);
        UserAccount user = users.findByIdForUpdate(userId).orElseThrow(() -> ApiException.notFound("Account"));
        if (user.getRegistrationBirthDate() == null) {
            throw ApiException.conflict(ErrorCode.PATIENT_BIRTH_DATE_MISSING,
                    "This account has no birth date. Ask a secretary to create the profile, then link it.");
        }
        patientService.requireNoDuplicate(user.getFirstName(), user.getLastName(), user.getRegistrationBirthDate(),
                null, confirmDuplicate);
        Patient patient = patients.saveAndFlush(profileFrom(user, CurrentUser.require().id()));
        resolve(request, Resolution.PROFILE_CREATED, patient.getId());
        return patient;
    }

    private PatientLinkRequest openRequestOf(UUID userId) {
        return requests.findByUserIdAndResolvedAtIsNull(userId)
                .orElseThrow(() -> ApiException.notFound("Pending link request"));
    }

    private void resolve(PatientLinkRequest request, Resolution how, UUID patientId) {
        request.resolve(how, patientId, CurrentUser.require().id(), clock.instant());
        requests.flush();
        audit.record(AuditAction.LINK, "PATIENT", patientId);
    }

    /** True while the account waits for an admin decision. */
    @Transactional(readOnly = true)
    public boolean isPending(UUID userId) {
        return requests.findByUserIdAndResolvedAtIsNull(userId).isPresent();
    }

    static ApiException pendingError() {
        return new ApiException(HttpStatus.CONFLICT, ErrorCode.PATIENT_PROFILE_PENDING,
                "Your patient file is being verified by the practice.");
    }
}
