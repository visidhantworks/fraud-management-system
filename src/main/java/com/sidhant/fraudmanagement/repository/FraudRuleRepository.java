package com.sidhant.fraudmanagement.repository;

import com.sidhant.fraudmanagement.entity.FraudRule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.math.BigDecimal;
import java.util.List;

public interface FraudRuleRepository extends JpaRepository<FraudRule, Long> {

    @org.springframework.data.jpa.repository.Query(value = "select revision from frm_rule_revision where singleton", nativeQuery = true)
    long currentRevision();

    interface Settings {
        String getRuleCode();
        BigDecimal getThreshold();
        Integer getTimeWindowMinutes();
        Integer getRiskPoints();
    }

    @org.springframework.data.jpa.repository.Query("""
            select r.ruleCode as ruleCode, r.threshold as threshold,
                   r.timeWindowMinutes as timeWindowMinutes, r.riskPoints as riskPoints
            from FraudRule r where r.ruleCode in :ruleCodes and r.enabled = true
            """)
    List<Settings> findEnabledSettings(@org.springframework.data.repository.query.Param("ruleCodes") Collection<String> ruleCodes);
}
