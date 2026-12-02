package com.cabinet.assistant.llm;

import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/** The model server cannot be reached or answered with an error. The rest of the application keeps working. */
public class AssistantUnavailableException extends ApiException {

    public AssistantUnavailableException(Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.ASSISTANT_UNAVAILABLE, "The assistant is not available right now.");
        initCause(cause);
    }
}
