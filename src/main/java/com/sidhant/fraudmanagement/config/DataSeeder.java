package com.sidhant.fraudmanagement.config;

import com.sidhant.fraudmanagement.entity.User;
import com.sidhant.fraudmanagement.enums.UserRole;
import com.sidhant.fraudmanagement.repository.UserRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;

@Configuration
@ConditionalOnProperty(name = "frm.seed-users.enabled", havingValue = "true")
public class DataSeeder {

    @Bean
    CommandLineRunner seedUsers(UserRepository userRepository, PasswordEncoder encoder, Environment environment) {
        return args -> {
            if (userRepository.count() != 0) {
                return;
            }
            User first = createUser("user1", "user1@test.com", UserRole.USER, "FRM_SEED_USER1", encoder, environment);
            User second = createUser("user2", "user2@test.com", UserRole.USER, "FRM_SEED_USER2", encoder, environment);
            User admin = createUser("FRM Admin", "admin@frm.com", UserRole.ADMIN, "FRM_SEED_ADMIN", encoder, environment);
            addSecurityQuestion(first, "What was the name of your first school?", "FRM_SEED_USER1_ANSWER", encoder, environment);
            addSecurityQuestion(second, "What is the name of your first pet?", "FRM_SEED_USER2_ANSWER", encoder, environment);
            // Resolve every required credential before writing any account.
            userRepository.saveAll(List.of(first, second, admin));
        };
    }

    private static User createUser(String name, String email, UserRole role, String prefix,
                                   PasswordEncoder encoder, Environment environment) {
        return new User(name, email,
                encoder.encode(requiredValue(environment, prefix + "_PASSWORD")),
                encoder.encode(requiredValue(environment, prefix + "_PIN")),
                role);
    }

    private static void addSecurityQuestion(User user, String question, String answerProperty,
                                            PasswordEncoder encoder, Environment environment) {
        user.setSecurityQuestion(question);
        user.setSecurityAnswerHash(encoder.encode(requiredValue(environment, answerProperty)));
    }

    private static String requiredValue(Environment environment, String property) {
        String value = environment.getRequiredProperty(property);
        if (value.isBlank()) {
            throw new IllegalStateException("Seed account setting must not be blank: " + property);
        }
        return value;
    }
}
