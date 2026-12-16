package com.sidhant.fraudmanagement;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.context.annotation.Bean;
import java.time.Clock;

@SpringBootApplication
@EnableScheduling
public class FraudmanagementApplication {

    @Bean
    Clock transactionClock() {
        return Clock.systemDefaultZone();
    }

	public static void main(String[] args) {
		SpringApplication.run(FraudmanagementApplication.class, args);
	}

}
