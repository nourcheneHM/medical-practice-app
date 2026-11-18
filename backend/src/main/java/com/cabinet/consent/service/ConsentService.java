package com.cabinet.consent.service;

import com.cabinet.common.config.AppProperties;
import com.cabinet.consent.domain.Consent;
import com.cabinet.consent.domain.ConsentRepository;
import com.cabinet.consent.domain.ConsentType;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Records consent with the current policy version ({@code app.consent.policy-version}). Insert-only. */
@Service
public class ConsentService {

    private final ConsentRepository consents;
    private final Clock clock;
    private final String policyVersion;

    public ConsentService(ConsentRepository consents, Clock clock, AppProperties props) {
        this.consents = consents;
        this.clock = clock;
        this.policyVersion = props.consent().policyVersion();
    }

    /** Joins the caller's transaction: the consent exists if and only if the registration commits. */
    @Transactional
    public Consent recordForUser(UUID userId, ConsentType type, UUID recordedBy) {
        return consents.save(Consent.forUser(userId, type, policyVersion, clock.instant(), recordedBy));
    }

    /** Consent attested by a staff member who created the profile; joins the caller's transaction. */
    @Transactional
    public Consent recordForPatient(UUID patientId, ConsentType type, UUID recordedBy) {
        return consents.save(Consent.forPatient(patientId, type, policyVersion, clock.instant(), recordedBy));
    }
}
