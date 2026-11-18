package com.cabinet.common.security;

import java.util.Optional;
import java.util.UUID;

/** Port used by the JWT converter to reload an account. Implemented by the {@code user} module. */
public interface AccountDirectory {

    Optional<AccountSnapshot> findById(UUID id);
}
