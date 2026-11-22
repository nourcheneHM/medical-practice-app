package com.cabinet.consent.service;

import com.cabinet.common.config.AppProperties;
import com.cabinet.consent.domain.Consent;
import com.cabinet.consent.domain.ConsentRepository;
import com.cabinet.consent.domain.ConsentType;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Records consent with the current policy version ({@code app.consent.policy-version}). Insert-only. */
@Service
public class ConsentService {

    @Autowired
    private ConsentRepository consents;
    @Autowired
    private Clock clock;
    @Autowired
    private AppProperties props;

    private String policyVersion;

    @PostConstruct
    void init() {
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
