package com.sidhant.fraudmanagement;

import com.sidhant.fraudmanagement.entity.ActiveSession;
import com.sidhant.fraudmanagement.entity.FraudAssessment;
import com.sidhant.fraudmanagement.entity.FraudRule;
import com.sidhant.fraudmanagement.entity.FraudRuleResult;
import com.sidhant.fraudmanagement.entity.Transaction;
import com.sidhant.fraudmanagement.entity.User;
import com.sidhant.fraudmanagement.repository.ActiveSessionRepository;
import com.sidhant.fraudmanagement.repository.FraudAssessmentRepository;
import com.sidhant.fraudmanagement.repository.FraudRuleRepository;
import com.sidhant.fraudmanagement.repository.FraudRuleResultRepository;
import com.sidhant.fraudmanagement.repository.TransactionRepository;
import com.sidhant.fraudmanagement.repository.UserRepository;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.dialect.PostgreSQLDialect;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class RepositoryQueryTests {

    @Test
    void newQueriesAndProjectionsInitializeWithThePostgresDialect() {
        var registry = new StandardServiceRegistryBuilder()
                .applySetting("hibernate.dialect", PostgreSQLDialect.class)
                .applySetting("hibernate.boot.allow_jdbc_metadata_access", false)
                .applySetting("hibernate.hbm2ddl.auto", "none")
                .build();
        try (var sessionFactory = new MetadataSources(registry)
                .addAnnotatedClass(User.class)
                .addAnnotatedClass(ActiveSession.class)
                .addAnnotatedClass(Transaction.class)
                .addAnnotatedClass(FraudAssessment.class)
                .addAnnotatedClass(FraudRuleResult.class)
                .addAnnotatedClass(FraudRule.class)
                .buildMetadata()
                .buildSessionFactory();
             var entityManager = sessionFactory.createEntityManager()) {
            var repositories = new JpaRepositoryFactory(entityManager);
            assertDoesNotThrow(() -> {
                repositories.getRepository(TransactionRepository.class);
                repositories.getRepository(ActiveSessionRepository.class);
                repositories.getRepository(UserRepository.class);
                repositories.getRepository(FraudAssessmentRepository.class);
                repositories.getRepository(FraudRuleResultRepository.class);
                repositories.getRepository(FraudRuleRepository.class);
            });
        } finally {
            StandardServiceRegistryBuilder.destroy(registry);
        }
    }
}
