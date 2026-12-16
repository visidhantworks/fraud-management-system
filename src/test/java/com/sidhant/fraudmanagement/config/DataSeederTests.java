package com.sidhant.fraudmanagement.config;

import com.sidhant.fraudmanagement.entity.User;
import com.sidhant.fraudmanagement.enums.UserRole;
import com.sidhant.fraudmanagement.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DataSeederTests {

    private final UserRepository users = mock(UserRepository.class);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final DataSeeder seeder = new DataSeeder();

    @Test
    void existingAccountsRemainUnchangedEvenWithoutSeedSettings() throws Exception {
        when(users.count()).thenReturn(1L);
        seeder.seedUsers(users, encoder, new MockEnvironment()).run();
        verify(users, never()).saveAll(any());
    }

    @Test
    void missingCredentialPreventsAllAccountWrites() {
        var environment = new MockEnvironment();
        assertThrows(IllegalStateException.class, () -> seeder.seedUsers(users, encoder, environment).run());
        verify(users, never()).saveAll(any());
    }

    @Test
    void explicitSeedCredentialsAreHashedAndRolesArePreserved() throws Exception {
        String fixture = UUID.randomUUID().toString();
        var environment = new MockEnvironment();
        for (var prefix : List.of("FRM_SEED_USER1", "FRM_SEED_USER2", "FRM_SEED_ADMIN")) {
            environment.setProperty(prefix + "_PASSWORD", fixture);
            environment.setProperty(prefix + "_PIN", fixture);
        }
        environment.setProperty("FRM_SEED_USER1_ANSWER", fixture);
        environment.setProperty("FRM_SEED_USER2_ANSWER", fixture);
        List<User> created = new ArrayList<>();
        when(users.saveAll(any())).thenAnswer(invocation -> {
            Iterable<User> values = invocation.getArgument(0);
            values.forEach(created::add);
            return created;
        });

        seeder.seedUsers(users, encoder, environment).run();

        assertEquals(List.of(UserRole.USER, UserRole.USER, UserRole.ADMIN),
                created.stream().map(User::getRole).toList());
        for (User user : created) {
            assertNotEquals(fixture, user.getPasswordHash());
            assertTrue(encoder.matches(fixture, user.getPasswordHash()));
            assertTrue(encoder.matches(fixture, user.getPinHash()));
        }
        assertTrue(encoder.matches(fixture, created.getFirst().getSecurityAnswerHash()));
        assertTrue(encoder.matches(fixture, created.get(1).getSecurityAnswerHash()));
    }
}
