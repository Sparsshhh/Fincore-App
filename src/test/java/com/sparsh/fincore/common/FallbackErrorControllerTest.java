package com.sparsh.fincore.common;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.RequestDispatcher;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * The forwarded case is tested here, without HTTP, because only the server can set the error attributes.
 * The direct request (a client asking for /error) is tested over HTTP in BadInputIT and RawHttpIT.
 */
class FallbackErrorControllerTest {

    private final FallbackErrorController controller = new FallbackErrorController(Clock.systemUTC());

    private ResponseEntity<ApiError> forwarded(int status) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, status);
        request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/api/v1/wallet;x=1");
        return controller.error(request);
    }

    @Test
    void aForwardedError_keepsItsStatus_inTheStandardShape_andNamesThePathThatFailed() {
        ResponseEntity<ApiError> response = forwarded(400);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(response.getBody().code()).isEqualTo("VALIDATION_FAILED");
        assertThat(response.getBody().path()).isEqualTo("/api/v1/wallet;x=1");
        assertThat(forwarded(404).getBody().code()).isEqualTo("NOT_FOUND");
        assertThat(forwarded(431).getStatusCode().value()).isEqualTo(400);   // an unlisted 4xx is still the client's
    }

    @Test
    void aForwardedServerError_staysAServerError_withNothingInternal() {
        ResponseEntity<ApiError> response = forwarded(500);

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody().code()).isEqualTo("INTERNAL_ERROR");
        assertThat(response.getBody().details()).isEmpty();
        assertThat(forwarded(503).getBody().code()).isEqualTo("TRY_AGAIN");
        assertThat(forwarded(999).getStatusCode().value()).isEqualTo(500);
    }

    @Test
    void aDirectRequest_withNoErrorStatus_isNotFound() {
        ResponseEntity<ApiError> response = controller.error(new MockHttpServletRequest("GET", "/error"));

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(response.getBody().code()).isEqualTo("NOT_FOUND");
        assertThat(response.getBody().path()).isEqualTo("/error");
    }
}
