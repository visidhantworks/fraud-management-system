package com.sidhant.fraudmanagement.config;

import com.sidhant.fraudmanagement.controller.AuthController;
import com.sidhant.fraudmanagement.controller.TransactionController;
import com.sidhant.fraudmanagement.dto.response.LoginResponse;
import com.sidhant.fraudmanagement.entity.User;
import com.sidhant.fraudmanagement.enums.UserRole;
import com.sidhant.fraudmanagement.repository.ActiveSessionRepository;
import com.sidhant.fraudmanagement.security.JwtAuthenticationFilter;
import com.sidhant.fraudmanagement.service.AuthService;
import com.sidhant.fraudmanagement.service.JwtService;
import com.sidhant.fraudmanagement.service.TransactionService;
import jakarta.servlet.Filter;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CsrfSecurityTests {

    private static final String CSRF_PATH = "/api/auth/csrf";
    private static final String LOGIN_PATH = "/api/auth/login";
    private static final String HEADER = "X-XSRF-TOKEN";
    private static final String COOKIE = "XSRF-TOKEN";
    private static final String EMAIL = "fixture@example.invalid";
    private static final String SESSION = "fixture-session";
    private static final String LOGIN_BODY = """
            {"email":"fixture@example.invalid","password":"synthetic-fixture"}
            """;
    private static final String PAYMENT_BODY = """
            {"amount":100,"pin":"fixture","latitude":28,"longitude":77,
             "idempotencyKey":"00000000-0000-4000-8000-000000000001"}
            """;

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private AuthService auth;
    private TransactionService transactions;
    private String bearer;

    @TestConfiguration
    @EnableWebMvc
    @EnableWebSecurity
    static class TestWebConfig {
        @Bean AuthService authService() { return mock(AuthService.class); }
        @Bean TransactionService transactionService() { return mock(TransactionService.class); }
        @Bean ActiveSessionRepository activeSessionRepository() { return mock(ActiveSessionRepository.class); }
        @Bean JwtService jwtService() { return new JwtService(UUID.randomUUID().toString()); }
        @Bean JwtAuthenticationFilter jwtAuthenticationFilter(JwtService jwt, ActiveSessionRepository sessions) {
            return new JwtAuthenticationFilter(jwt, sessions);
        }
        @Bean AuthController authController(AuthService auth, CsrfTokenRepository tokens) {
            return new AuthController(auth, tokens);
        }
        @Bean TransactionController transactionController(TransactionService payments) {
            return new TransactionController(payments);
        }
    }

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(SecurityConfig.class, TestWebConfig.class);
        context.refresh();

        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        auth = context.getBean(AuthService.class);
        transactions = context.getBean(TransactionService.class);

        var sessions = context.getBean(ActiveSessionRepository.class);
        var identity = mock(ActiveSessionRepository.SessionIdentity.class);
        when(identity.getId()).thenReturn(42L);
        when(identity.getEmail()).thenReturn(EMAIL);
        when(identity.getRole()).thenReturn(UserRole.USER);
        when(identity.getLastActivityAt()).thenReturn(LocalDateTime.now());
        when(sessions.findActiveIdentity(SESSION, EMAIL)).thenReturn(Optional.of(identity));

        var user = new User("Fixture", EMAIL, null, null, UserRole.USER);
        String token = context.getBean(JwtService.class).generateToken(user, SESSION);
        bearer = "Bearer " + token;
        when(auth.login(any())).thenReturn(new LoginResponse(42L, "Fixture", EMAIL, UserRole.USER, token));
        when(transactions.getMyTransactions(42L)).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        if (context != null) context.close();
    }

    private record CsrfFixture(Cookie cookie, String maskedToken) {}

    private CsrfFixture bootstrap() throws Exception {
        MvcResult result = mvc.perform(get(CSRF_PATH).secure(true))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();
        Cookie cookie = result.getResponse().getCookie(COOKIE);
        assertNotNull(cookie);
        assertTrue(cookie.isHttpOnly());
        assertTrue(cookie.getSecure());
        assertEquals("Strict", cookie.getAttribute("SameSite"));
        assertEquals("/", cookie.getPath());
        assertNull(cookie.getDomain());
        assertNull(result.getRequest().getSession(false));

        var body = new ObjectMapper().readTree(result.getResponse().getContentAsString());
        assertEquals(HEADER, body.get("headerName").asString());
        String masked = body.get("token").asString();
        assertFalse(masked.isBlank());
        assertNotEquals(cookie.getValue(), masked);
        return new CsrfFixture(cookie, masked);
    }

    @Test
    void missingCookieOrHeaderRejectsLoginBeforeServiceRuns() throws Exception {
        mvc.perform(post(LOGIN_PATH).contentType(MediaType.APPLICATION_JSON).content(LOGIN_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        var csrf = bootstrap();
        mvc.perform(post(LOGIN_PATH).cookie(csrf.cookie()).contentType(MediaType.APPLICATION_JSON).content(LOGIN_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        verifyNoInteractions(auth);
    }

    @Test
    void mismatchedCookieAndTokenCannotAuthorizeLogin() throws Exception {
        var first = bootstrap();
        var second = bootstrap();
        mvc.perform(post(LOGIN_PATH).cookie(first.cookie()).header(HEADER, second.maskedToken())
                        .contentType(MediaType.APPLICATION_JSON).content(LOGIN_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        verifyNoInteractions(auth);
    }

    @Test
    void matchingMaskedTokenAllowsLoginAndClearsCookieWithoutCreatingSession() throws Exception {
        var csrf = bootstrap();
        var result = mvc.perform(post(LOGIN_PATH).cookie(csrf.cookie()).header(HEADER, csrf.maskedToken())
                        .contentType(MediaType.APPLICATION_JSON).content(LOGIN_BODY))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("USER")).andReturn();
        verify(auth).login(any());
        Cookie cleared = result.getResponse().getCookie(COOKIE);
        assertNotNull(cleared);
        assertEquals(0, cleared.getMaxAge());
        assertNull(result.getRequest().getSession(false));
    }

    @Test
    void paymentAndChallengeRequireCsrfEvenWithValidJwt() throws Exception {
        var csrf = bootstrap();
        mvc.perform(post("/api/transactions").header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON).content(PAYMENT_BODY))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        mvc.perform(post("/api/transactions/security-challenge").header("Authorization", bearer)
                        .cookie(csrf.cookie()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"transactionId\":\"fixture\",\"answer\":\"fixture\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(transactions);
        mvc.perform(post("/api/transactions").header("Authorization", bearer)
                        .cookie(csrf.cookie()).header(HEADER, csrf.maskedToken())
                        .contentType(MediaType.APPLICATION_JSON).content(PAYMENT_BODY))
                .andExpect(status().isOk());
        mvc.perform(post("/api/transactions/security-challenge").header("Authorization", bearer)
                        .cookie(csrf.cookie()).header(HEADER, csrf.maskedToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"transactionId\":\"fixture\",\"answer\":\"fixture\"}"))
                .andExpect(status().isOk());
        verify(transactions).makePayment(eq(42L), any());
        verify(transactions).verifySecurityChallenge(eq(42L), any());
    }

    @Test
    void csrfTokenDoesNotReplaceJwtAuthentication() throws Exception {
        var csrf = bootstrap();
        mvc.perform(post("/api/transactions").cookie(csrf.cookie()).header(HEADER, csrf.maskedToken())
                        .contentType(MediaType.APPLICATION_JSON).content(PAYMENT_BODY))
                .andExpect(status().isForbidden());
        verifyNoInteractions(transactions);
    }

    @Test
    void authenticatedReadsDoNotRequireCsrfAndLogoutDoes() throws Exception {
        mvc.perform(get("/api/transactions/my").header("Authorization", bearer)).andExpect(status().isOk());
        verify(transactions).getMyTransactions(42L);
        mvc.perform(post("/api/auth/logout").header("Authorization", bearer))
                .andExpect(status().isForbidden());
        verify(auth, never()).logout(anyLong(), anyString());
        var csrf = bootstrap();
        var result = mvc.perform(post("/api/auth/logout").header("Authorization", bearer)
                        .cookie(csrf.cookie()).header(HEADER, csrf.maskedToken()))
                .andExpect(status().isOk()).andReturn();
        verify(auth).logout(42L, SESSION);
        assertEquals(0, result.getResponse().getCookie(COOKIE).getMaxAge());
    }
}
