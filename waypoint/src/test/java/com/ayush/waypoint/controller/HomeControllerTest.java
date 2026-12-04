package com.ayush.waypoint.controller;

import com.ayush.waypoint.service.ClickCounter;
import com.ayush.waypoint.service.ShortUrlService;
import com.ayush.waypoint.service.ShortUrlService.Resolution;
import com.ayush.waypoint.service.ShortUrlService.Status;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class HomeControllerTest {

    private static final long ID = 100_050L;
    private static final String TARGET = "https://example.com/target";

    @Mock
    private ShortUrlService service;
    @Mock
    private ClickCounter clickCounter;

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    private HomeController controller() {
        return new HomeController(service, clickCounter, registry);
    }

    @Test
    void successfulRedirectIs307AndCountsTheClickAfterTheLookup() throws Exception {
        when(service.resolve("abc")).thenReturn(new Resolution(Status.FOUND, ID, TARGET));

        ModelAndView result = controller().redirect("abc", response);

        InOrder order = inOrder(service, clickCounter);
        order.verify(service).resolve("abc");
        order.verify(clickCounter).record(ID);

        MockHttpServletResponse rendered = new MockHttpServletResponse();
        ((RedirectView) result.getView()).render(Map.of(), new MockHttpServletRequest(), rendered);
        assertThat(rendered.getStatus()).isEqualTo(307);
        assertThat(rendered.getHeader("Location")).isEqualTo(TARGET);
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        assertThat(registry.find("waypoint.redirect").tag("outcome", "found").timer().count()).isEqualTo(1);
    }

    @Test
    void unknownCodeIs404AndIsNotCounted() {
        when(service.resolve("nope")).thenReturn(new Resolution(Status.NOT_FOUND, null, null));

        ModelAndView result = controller().redirect("nope", response);

        assertThat(result.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(result.getViewName()).isEqualTo("not-found");
        verify(clickCounter, never()).record(anyLong());
    }

    @Test
    void expiredOrUsedLinkIs410AndIsNotCounted() {
        when(service.resolve("old")).thenReturn(new Resolution(Status.GONE, null, null));

        ModelAndView result = controller().redirect("old", response);

        assertThat(result.getStatus()).isEqualTo(HttpStatus.GONE);
        assertThat(result.getViewName()).isEqualTo("gone");
        verify(clickCounter, never()).record(anyLong());
        assertThat(registry.find("waypoint.redirect").tag("outcome", "gone").timer().count()).isEqualTo(1);
    }

    @Test
    void infrastructureFailuresSurfaceInsteadOfBecomingNotFound() {
        when(service.resolve("abc")).thenThrow(new DataAccessResourceFailureException("database down"));

        assertThatThrownBy(() -> controller().redirect("abc", response))
                .isInstanceOf(DataAccessResourceFailureException.class);
        verify(clickCounter, never()).record(anyLong());
        assertThat(registry.find("waypoint.redirect").tag("outcome", "error").timer().count()).isEqualTo(1);
    }
}
