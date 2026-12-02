package com.cabinet.assistant.help;

import com.cabinet.assistant.Language;
import com.cabinet.assistant.help.HelpDtos.HelpAnswer;
import com.cabinet.assistant.help.HelpDtos.HelpQuestion;
import com.cabinet.common.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Help assistant, open to visitors: the role comes from the token when one is sent (and is then verified like on
 * every endpoint); without a token the caller is a visitor and only retrieves the pages written for visitors.
 */
@RestController
@RequestMapping("/api/v1/assistant/help")
@Tag(name = "Assistant")
public class HelpAssistantController {

    @Autowired
    private HelpAssistantService service;

    @PostMapping
    @Operation(summary = "Ask how to use the application (answer from the guide, in the requested language)")
    public HelpAnswer ask(@Valid @RequestBody HelpQuestion request) {
        return service.ask(request.question(), currentRole(), Language.of(request.language()));
    }

    /** PATIENT, DOCTOR, SECRETARY, ADMIN become the audience names of the guide; no token means visitor. */
    static String currentRole() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AuthenticatedUser user
                ? user.role().name().toLowerCase(Locale.ROOT) : "visitor";
    }
}
