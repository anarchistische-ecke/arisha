package ru.vzljot.platform.identity;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.ApiExceptionHandler;
import ru.vzljot.platform.readings.ReadingModels.*;
import ru.vzljot.platform.readings.ReadingsController;
import ru.vzljot.platform.readings.ReadingsService;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = ReadingsApiTest.Config.class)
@WebAppConfiguration
class ReadingsApiTest {
    static final UUID DEVICE = UUID.fromString("50000000-0000-0000-0000-000000000001");
    static final String BASE = "/api/v1/devices/" + DEVICE;
    static final Instant START = Instant.parse("2026-09-20T00:00:00Z");
    static final Instant END = Instant.parse("2026-09-21T00:00:00Z");
    @Autowired WebApplicationContext context;
    @Autowired ReadingsService service;
    MockMvc mvc;

    @BeforeEach
    void setup() {
        reset(service);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void requiresAuthenticationAndReadingPermissionOnBothEndpoints() throws Exception {
        for (var suffix : List.of("/reading-channels", "/readings?start=" + START + "&end=" + END)) {
            mvc.perform(get(BASE + suffix)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
            mvc.perform(get(BASE + suffix).with(user("employee").authorities(new SimpleGrantedAuthority("inventory.read"))))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        verifyNoInteractions(service);
    }

    @Test
    void viewerCanReadAndNullsRemainExplicitInJson() throws Exception {
        var query = new Query(DEVICE, START, END, List.of("T1"), "RAW_HOURLY");
        var source = new Source("SYNTHETIC", "synthetic.hourly", "test", END, "Europe/Moscow", 3600);
        var channels = List.of(new Channel("T1", "Температура", "°C"));
        when(service.channels(DEVICE)).thenReturn(new Channels(DEVICE, 1101, channels, List.of("RAW_HOURLY"), source, START, END, List.of()));
        mvc.perform(get(BASE + "/reading-channels").with(user("viewer").authorities(new SimpleGrantedAuthority("readings.read"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.source.kind").value("SYNTHETIC"));
        when(service.read(DEVICE, START, END, List.of("T1"), "RAW_HOURLY", null, 200))
                .thenReturn(new Page(List.of(new Row(START, Map.of("T1", new Value(null, Quality.NULL_VALUE)))),
                        null, 24, END, List.of(), query, source, channels));
        mvc.perform(get(BASE + "/readings").param("start", START.toString()).param("end", END.toString()).param("channels", "T1")
                        .with(user("viewer").authorities(new SimpleGrantedAuthority("readings.read"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].values.T1.quality").value("NULL_VALUE"))
                .andExpect(jsonPath("$.items[0].values.T1.value").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.nextCursor").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void malformedAndMissingParametersReturnProblemInsteadOfInternalError() throws Exception {
        for (var path : List.of(BASE + "/readings?start=bad&end=" + END,
                BASE + "/readings?start=" + START,
                BASE + "/readings?start=" + START + "&end=" + END + "&limit=wrong",
                "/api/v1/devices/not-a-uuid/reading-channels")) {
            mvc.perform(get(path).with(user("viewer").authorities(new SimpleGrantedAuthority("readings.read"))))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").isString());
        }
        verifyNoInteractions(service);
    }

    @Test
    void returnsExportSuggestionAndSourceFailureAsProblems() throws Exception {
        var query = new Query(DEVICE, START, END, List.of("T1"), "RAW_HOURLY");
        when(service.read(any(), any(), any(), any(), any(), any(), anyInt()))
                .thenThrow(new ApiException(HttpStatus.CONTENT_TOO_LARGE, "READING_RANGE_REQUIRES_EXPORT", "Нужен экспорт.", query));
        mvc.perform(get(BASE + "/readings").param("start", START.toString()).param("end", END.toString())
                        .with(user("viewer").authorities(new SimpleGrantedAuthority("readings.read"))))
                .andExpect(status().is(413)).andExpect(jsonPath("$.suggestedExport.deviceId").value(DEVICE.toString()));
        when(service.channels(DEVICE)).thenThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "READINGS_SOURCE_UNAVAILABLE", "Источник недоступен."));
        mvc.perform(get(BASE + "/reading-channels").with(user("viewer").authorities(new SimpleGrantedAuthority("readings.read"))))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("READINGS_SOURCE_UNAVAILABLE"));
    }

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfig.class, SessionAuthenticationFilter.class, ReadingsController.class, ApiExceptionHandler.class})
    static class Config {
        @Bean ReadingsService readingsService() { return mock(ReadingsService.class); }
        @Bean IdentityService identityService() { return mock(IdentityService.class); }
        @Bean ObjectMapper objectMapper() { return JsonMapper.builder().build(); }
        @Bean IdentityProperties identityProperties() {
            return new IdentityProperties("VZLJOT_SESSION", false, Duration.ofMinutes(30),
                    Duration.ofHours(12), Duration.ofMinutes(5), 5, Duration.ofMinutes(15));
        }
    }
}
