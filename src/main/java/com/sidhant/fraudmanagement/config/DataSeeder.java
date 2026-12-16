package com.sidhant.fraudmanagement.config;

import com.sidhant.fraudmanagement.entity.User;
import com.sidhant.fraudmanagement.enums.UserRole;
import com.sidhant.fraudmanagement.repository.UserRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
@ConditionalOnProperty(name = "frm.seed-users.enabled", havingValue = "true", matchIfMissing = true)
public class DataSeeder {

    @Bean
    CommandLineRunner seedUsers(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder
    ) {
        return args -> {
            if (userRepository.count() == 0) {

                User user1 = new User(
                        "user1",
                        "user1@test.com",
                        passwordEncoder.encode("password123"),
                        passwordEncoder.encode("1234"),
                        UserRole.USER
                );

                User user2 = new User(
                        "user2",
                        "user2@test.com",
                        passwordEncoder.encode("password456"),
                        passwordEncoder.encode("5678"),
                        UserRole.USER
                );

                User admin = new User(
                        "FRM Admin",
                        "admin@frm.com",
                        passwordEncoder.encode("admin123"),
                        passwordEncoder.encode("9999"),
                        UserRole.ADMIN
                );

                user1.setSecurityQuestion("What was the name of your first school?");
                user1.setSecurityAnswerHash(passwordEncoder.encode("DPS"));
                user2.setSecurityQuestion("What is the name of your first pet?");
                user2.setSecurityAnswerHash(passwordEncoder.encode("Leo"));
                userRepository.save(user1);
                userRepository.save(user2);
                userRepository.save(admin);
            }
        };
    }
}
