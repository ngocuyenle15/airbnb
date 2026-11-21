package com.userservice.entity;

import com.userservice.dto.identity.ClientTokenExchangeResponse;
import com.userservice.dto.request.UserUpdateRequestDTO;
import com.userservice.mapper.UserMapper;
import com.userservice.repository.EmergencyContactRepository;
import com.userservice.repository.HostProfileRepository;
import com.userservice.repository.IdentityClient;
import com.userservice.repository.UserAddressRepository;
import com.userservice.repository.UserPreferenceRepository;
import com.userservice.repository.UserRepository;
import com.userservice.service.CloudinaryService;
import com.userservice.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** U5: date of birth is a calendar date, not a timestamp (no time-of-day / time-zone drift). */
@SpringBootTest
@ActiveProfiles("test")
class DateOfBirthTypeTest {

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    void generatedSchemaStoresDateOfBirthAsDate() {
        String type = jdbcTemplate.queryForObject(
                "select data_type from information_schema.columns "
                        + "where upper(table_name) = 'USERS' and upper(column_name) = 'DATE_OF_BIRTH'",
                String.class);
        assertThat(type).isEqualToIgnoringCase("DATE");
    }

    @Test
    void updateMeStoresAndReturnsTheExactCalendarDate() {
        UserRepository userRepository = mock(UserRepository.class);
        IdentityClient identityClient = mock(IdentityClient.class);
        UserService service = new UserService(userRepository, mock(UserPreferenceRepository.class),
                mock(HostProfileRepository.class), mock(UserAddressRepository.class),
                mock(EmergencyContactRepository.class), identityClient, mock(UserMapper.class),
                mock(CloudinaryService.class), mock(KafkaTemplate.class), mock(ObjectMapper.class));
        User user = new User();
        user.setKeycloakUserId("kc-1");
        user.setFirstName("A");
        user.setLastName("B");
        when(userRepository.findByKeycloakUserId("kc-1")).thenReturn(Optional.of(user));
        when(userRepository.save(user)).thenReturn(user);
        when(identityClient.exchangeClientToken(any()))
                .thenReturn(ClientTokenExchangeResponse.builder().accessToken("t").build());
        LocalDate dob = LocalDate.of(1990, 2, 28);

        var response = service.updateMe("kc-1", new UserUpdateRequestDTO(null, null, dob, null, null));

        Object stored = user.getDateOfBirth();
        assertThat(stored).isEqualTo(dob);
        assertThat(response.dateOfBirth()).isEqualTo(dob);
    }
}
