package com.cabinet.user.service;

import com.cabinet.common.security.AccountDirectory;
import com.cabinet.common.security.AccountSnapshot;
import com.cabinet.user.domain.UserAccountRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Database-backed account lookup used by the JWT converter on every authenticated request (no cache). */
@Service
public class UserAccountDirectory implements AccountDirectory {

    @Autowired
    private UserAccountRepository repository;

    @Override
    @Transactional(readOnly = true)
    public Optional<AccountSnapshot> findById(UUID id) {
        return repository.findById(id)
                .map(u -> new AccountSnapshot(u.getId(), u.getRole(), u.isEnabled(), u.getTokenVersion(),
                        u.isMustChangePassword()));
    }
}
