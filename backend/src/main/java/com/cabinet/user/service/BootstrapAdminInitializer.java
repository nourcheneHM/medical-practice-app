package com.cabinet.user.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Runs the bootstrap at startup. An exception here (invalid configuration) stops the application. */
@Component
public class BootstrapAdminInitializer implements ApplicationRunner {

    @Autowired
    private BootstrapAdminService service;
    @Autowired
    private BootstrapAdminProperties props;

    @Override
    public void run(ApplicationArguments args) {
        service.bootstrap(props.email(), props.password());
    }
}
