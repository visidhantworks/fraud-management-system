package com.sidhant.fraudmanagement.service;

import com.sidhant.fraudmanagement.dto.request.PythonFraudAnalysisRequest;
import com.sidhant.fraudmanagement.dto.response.PythonFraudAnalysisResponse;
import com.sidhant.fraudmanagement.exception.FraudAnalysisUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.concurrent.TimeUnit;

@Service
public class PythonFraudAnalysisService {

    private static final Logger log = LoggerFactory.getLogger(PythonFraudAnalysisService.class);

    private final RestClient restClient;
    private final String analysisUrl;

    public PythonFraudAnalysisService(RestClient.Builder builder, @Value("${PYTHON_ANALYSIS_URL:}") String analysisUrl) {
        this.analysisUrl = analysisUrl.strip();
        restClient = this.analysisUrl.isEmpty() ? builder.build() : builder.baseUrl(this.analysisUrl).build();
    }

    public PythonFraudAnalysisResponse analyze(PythonFraudAnalysisRequest request) {
        if (analysisUrl.isEmpty()) {
            log.warn("Fraud analysis is unavailable because PYTHON_ANALYSIS_URL is missing");
            throw new FraudAnalysisUnavailableException();
        }

        long start = System.nanoTime();
        PythonFraudAnalysisResponse response;
        try {
            response = restClient.post()
                    .uri("/analyze")
                    .body(request)
                    .retrieve()
                    .body(PythonFraudAnalysisResponse.class);
        } catch (RestClientException | IllegalArgumentException exception) {
            log.warn("Fraud analysis request failed after {} ms ({})", elapsedMillis(start),
                    exception.getClass().getSimpleName());
            throw new FraudAnalysisUnavailableException();
        }

        if (response == null || !response.isValidFor(request)) {
            log.warn("Fraud analysis returned an invalid or incomplete response after {} ms", elapsedMillis(start));
            throw new FraudAnalysisUnavailableException();
        }

        log.debug("Fraud analysis completed in {} ms", elapsedMillis(start));
        return response;
    }

    private long elapsedMillis(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
