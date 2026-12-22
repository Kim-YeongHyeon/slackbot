package com.jirabot.slack.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.jirabot.slack.nightly.NightlyReportService;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class NightlyReportAdminControllerTest {

    private NightlyReportService service;
    private NightlyReportAdminController controller;

    @BeforeEach
    void setUp() {
        service = mock(NightlyReportService.class);
        controller = new NightlyReportAdminController(service);
    }

    @Test
    void dryRunUserIsPassedThrough() {
        ResponseEntity<Object> res = controller.run(Map.of("dryRunUser", " UTESTER1 "));
        assertThat(res.getStatusCode().value()).isEqualTo(202);
        assertThat(res.getBody()).isEqualTo(Map.of("queued", true, "target", "dm"));
        verify(service).submit("UTESTER1");
    }

    @Test
    void noBodyPostsToChannel() {
        ResponseEntity<Object> res = controller.run(null);
        assertThat(res.getStatusCode().value()).isEqualTo(202);
        verify(service).submit(null);
    }

    @Test
    void malformedUserIdIsRejected() {
        ResponseEntity<Object> res = controller.run(Map.of("dryRunUser", "#general"));
        assertThat(res.getStatusCode().value()).isEqualTo(400);
        verify(service, never()).submit(any());
    }

    @Test
    void busyOrDisabledIsConflict() {
        doThrow(new IllegalStateException("이미 만드는 중")).when(service).submit(any());
        ResponseEntity<Object> res = controller.run(Map.of());
        assertThat(res.getStatusCode().value()).isEqualTo(409);
        assertThat(res.getBody()).isEqualTo(Map.of("error", "이미 만드는 중"));
    }
}
