package org.hvtra.commonservice.common_core.exception;

import org.hvtra.commonservice.common_core.domain.constants.ErrorEnum;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;


import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BaseGlobalExceptionHandlerTest {

    @RestControllerAdvice
    static class Handler extends BaseGlobalExceptionHandler {
    }

    @RestController
    static class LogController {
        @GetMapping("/logs/{id}")
        String get() {
            return "ok";
        }

        @GetMapping("/forbidden")
        String forbidden() {
            throw new AppException(ErrorEnum.FORBIDDEN);
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new LogController())
            .setControllerAdvice(new Handler())
            .build();

    @Test
    void wrongMethodReturns405WithAllowHeader() throws Exception {
        mvc.perform(put("/logs/836")).andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", "GET"))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        mvc.perform(delete("/logs/836")).andExpect(status().isMethodNotAllowed());
    }

    @Test
    void forbiddenAppExceptionReturns403() throws Exception {
        mvc.perform(get("/forbidden")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void otherAppExceptionsStayBadRequest() {
        ResponseEntity<?> response = new Handler().handleNotFoundException(new AppException(ErrorEnum.NOT_FOUND));
        assertThat(response.getStatusCode().value()).isEqualTo(400);
    }
}
