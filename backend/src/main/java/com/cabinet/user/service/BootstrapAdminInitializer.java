package com.cabinet.user.service;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Runs the bootstrap at startup. An exception here (invalid configuration) stops the application. */
@Component
public class BootstrapAdminInitializer implements ApplicationRunner {

    private final BootstrapAdminService service;
    private final BootstrapAdminProperties props;

    public BootstrapAdminInitializer(BootstrapAdminService service, BootstrapAdminProperties props) {
        this.service = service;
        this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) {
        service.bootstrap(props.email(), props.password());
    }
}
