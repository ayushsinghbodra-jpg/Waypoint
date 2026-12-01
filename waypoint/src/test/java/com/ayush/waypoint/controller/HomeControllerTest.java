package com.ayush.waypoint.controller;

import com.ayush.waypoint.exception.NotFoundException;
import com.ayush.waypoint.service.ShortUrlService;
import com.ayush.waypoint.utils.UrlShortUtil;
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

    private final UrlShortUtil util = new UrlShortUtil("unit-test-salt");
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    private HomeController controller() {
        return new HomeController(service, util, new SimpleMeterRegistry());
    }

    @Test
    void successfulRedirectIs307AndCountsTheClickAfterTheLookup() throws Exception {
        when(service.findById(ID)).thenReturn(TARGET);

        ModelAndView result = controller().redirect(util.encode(ID), response);

        InOrder order = inOrder(service);
        order.verify(service).findById(ID);
        order.verify(service).increaseCount(ID);

        MockHttpServletResponse rendered = new MockHttpServletResponse();
        ((RedirectView) result.getView()).render(Map.of(), new MockHttpServletRequest(), rendered);
        assertThat(rendered.getStatus()).isEqualTo(307);
        assertThat(rendered.getHeader("Location")).isEqualTo(TARGET);
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
    }

    @Test
    void unknownIdIs404AndIsNotCounted() {
        when(service.findById(ID)).thenThrow(new NotFoundException("missing"));

        ModelAndView result = controller().redirect(util.encode(ID), response);

        assertThat(result.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(result.getViewName()).isEqualTo("not-found");
        verify(service, never()).increaseCount(anyLong());
    }

    @Test
    void malformedCodeIs404AndTouchesNothing() {
        ModelAndView result = controller().redirect("!!!", response);

        assertThat(result.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        verifyNoInteractions(service);
    }

    @Test
    void infrastructureFailuresSurfaceInsteadOfBecomingNotFound() {
        when(service.findById(ID)).thenThrow(new DataAccessResourceFailureException("database down"));

        assertThatThrownBy(() -> controller().redirect(util.encode(ID), response))
                .isInstanceOf(DataAccessResourceFailureException.class);
        verify(service, never()).increaseCount(anyLong());
    }
}
