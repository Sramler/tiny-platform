package com.tiny.web.sys.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

class UserAuthPasswordLookupServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final UserAuthPasswordLookupService service =
            new UserAuthPasswordLookupService(jdbc, JsonMapper.builder().build());

    @Test
    void readsConfigurationUsingJackson3() {
        when(jdbc.queryForObject(anyString(), eq(String.class), eq(7L)))
                .thenReturn("{\"password\":\"test-hash\",\"enabled\":true}");
        assertThat(service.findLocalPasswordConfiguration(7L))
                .contains(Map.of("password", "test-hash", "enabled", true));
    }

    @Test
    void rejectsMalformedAndMissingConfiguration() {
        when(jdbc.queryForObject(anyString(), eq(String.class), eq(7L)))
                .thenReturn("{invalid", " ")
                .thenThrow(new EmptyResultDataAccessException(1));
        assertThat(service.findLocalPasswordConfiguration(7L)).isEmpty();
        assertThat(service.findLocalPasswordConfiguration(7L)).isEmpty();
        assertThat(service.findLocalPasswordConfiguration(7L)).isEmpty();
    }
}
