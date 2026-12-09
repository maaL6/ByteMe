package org.example;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.hibernate.exception.GenericJDBCException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.MediaType;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.example.common.BusinessException;
import org.example.controller.AuthController;
import org.example.controller.AuthJsonAdvice;
import org.example.dto.*;
import org.example.entity.AccountStatus;
import org.example.repository.AccountRepository;
import org.example.service.*;
import org.example.config.SecurityConfiguration;
import org.example.platform.security.LoginRateLimiter;
import org.example.shared.api.Role;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AuthController.class)
@ActiveProfiles("test")
@Import(SecurityConfiguration.class)
class AuthWebAndServiceTest {

    @Autowired MockMvc http;
    @Autowired ObjectMapper mapper;
    @MockitoBean RegisterService registerService;
    @MockitoBean LoginService loginService;
    @MockitoBean LoginRateLimiter limiter;
    @MockitoBean JwtDecoder decoder;

    AccountRepository repository;
    PasswordHasher passwords;
    TokenIssuer tokens;
    LoginService realLoginService;
    RegisterService realRegisterService;

    @BeforeEach
    void setUp() {
        repository = mock(AccountRepository.class);
        passwords = mock(PasswordHasher.class);
        tokens = mock(TokenIssuer.class);
        when(passwords.hash(anyString())).thenReturn("hashed-pass");
        when(passwords.matches(eq("Secret123!"), eq("hashed-pass"))).thenReturn(true);
        when(passwords.matches(eq("WrongPass"), eq("hashed-pass"))).thenReturn(false);

        realLoginService = new LoginService(repository, passwords, tokens);
        realRegisterService = new RegisterService(repository, passwords);
    }

    @Test
    void registerServiceSuccess() {
        when(repository.existsByEmailOrPhone("user@example.com", "0900000001")).thenReturn(false);
        var expected = new AccountRecord("1", "Nguyen Van A", "user@example.com", "0900000001", Role.CUSTOMER, AccountStatus.ACTIVE);
        when(repository.createCustomer(any())).thenReturn(expected);

        var result = realRegisterService.register(new RegisterCommand("Nguyen Van A", "user@example.com", "0900000001", "Secret123!", "Secret123!"));
        assertEquals("1", result.id());
        assertEquals("user@example.com", result.email());
        assertEquals(Role.CUSTOMER, result.role());
    }

    @Test
    void registerServicePasswordMismatch() {
        var ex = assertThrows(AuthFailure.class, () ->
            realRegisterService.register(new RegisterCommand("Nguyen Van A", "user@example.com", "0900000001", "Secret123!", "Mismatch!"))
        );
        assertEquals("PASSWORD_MISMATCH", ex.code());
    }

    @Test
    void registerServiceDuplicateAccount() {
        when(repository.existsByEmailOrPhone("dup@example.com", "0900000002")).thenReturn(true);
        assertThrows(DuplicateAccountException.class, () ->
            realRegisterService.register(new RegisterCommand("Nguyen Van A", "dup@example.com", "0900000002", "Secret123!", "Secret123!"))
        );
    }

    @Test
    void loginServiceSuccess() {
        var user = new AccountRecord("10", "User Ten", "ten@example.com", "0900000010", Role.CUSTOMER, AccountStatus.ACTIVE);
        when(repository.findCredentialByEmail("ten@example.com"))
                .thenReturn(Optional.of(new AccountCredential(user, "hashed-pass")));
        when(tokens.issue(any())).thenReturn(new AccessToken("mock-token", 5400, java.time.Instant.now().plusSeconds(5400)));

        var result = realLoginService.login(new LoginCommand("ten@example.com", "Secret123!"));
        assertEquals("mock-token", result.token().value());
        assertEquals("User Ten", result.user().fullName());
    }

    @Test
    void loginServiceInvalidCredentials() {
        var user = new AccountRecord("10", "User Ten", "ten@example.com", "0900000010", Role.CUSTOMER, AccountStatus.ACTIVE);
        when(repository.findCredentialByEmail("ten@example.com"))
                .thenReturn(Optional.of(new AccountCredential(user, "hashed-pass")));

        var ex = assertThrows(AuthFailure.class, () ->
            realLoginService.login(new LoginCommand("ten@example.com", "WrongPass"))
        );
        assertEquals("INVALID_CREDENTIALS", ex.code());
    }

    @Test
    void loginServiceAccountLocked() {
        var user = new AccountRecord("10", "User Ten", "ten@example.com", "0900000010", Role.CUSTOMER, AccountStatus.LOCKED);
        when(repository.findCredentialByEmail("ten@example.com"))
                .thenReturn(Optional.of(new AccountCredential(user, "hashed-pass")));

        var ex = assertThrows(AuthFailure.class, () ->
            realLoginService.login(new LoginCommand("ten@example.com", "Secret123!"))
        );
        assertEquals("ACCOUNT_NOT_ACTIVE", ex.code());
    }

    @Test
    void webRegisterEndpoint() throws Exception {
        var user = new AccountRecord("1", "Nguyen Van A", "a@example.com", "0900000001", Role.CUSTOMER, AccountStatus.ACTIVE);
        when(registerService.register(any())).thenReturn(user);

        http.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                            "fullName": "Nguyen Van A",
                            "email": "a@example.com",
                            "phone": "0900000001",
                            "password": "Password123!",
                            "confirmPassword": "Password123!"
                        }
                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("1"))
                .andExpect(jsonPath("$.email").value("a@example.com"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"));
    }

    @Test
    void webLoginEndpoint() throws Exception {
        var user = new AccountRecord("1", "Nguyen Van A", "a@example.com", "0900000001", Role.CUSTOMER, AccountStatus.ACTIVE);
        var token = new AccessToken("jwt-token-abc", 5400, java.time.Instant.now().plusSeconds(5400));
        when(loginService.login(any())).thenReturn(new LoginResult(token, user));

        http.perform(post("/api/auth/token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                            "email": "a@example.com",
                            "password": "Password123!"
                        }
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("jwt-token-abc"))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(5400))
                .andExpect(jsonPath("$.user.id").value("1"));
    }

    @Test
    void authJsonAdviceEnforcesBodySizeLimitEarlyAndPreservesStrictValidation() throws Exception {
        byte[] boundaryPayload = buildRegisterJsonOfSize(16 * 1024);
        assertEquals(16 * 1024, boundaryPayload.length);
        var user = new AccountRecord("1", "Nguyen Van A", "a@example.com", "0900000001", Role.CUSTOMER, AccountStatus.ACTIVE);
        when(registerService.register(any())).thenReturn(user);

        http.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(boundaryPayload))
                .andExpect(status().isCreated());

        byte[] oversizedPayload = buildRegisterJsonOfSize(16 * 1024 + 1);
        http.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(oversizedPayload))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));

        http.perform(post("/api/auth/token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(oversizedPayload))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));

        // Verify streaming rejection does not read the entire 256 KB body without Content-Length
        var advice = new AuthJsonAdvice(mapper);
        var readCount = new AtomicInteger();
        byte[] huge = buildRegisterJsonOfSize(256 * 1024);
        HttpInputMessage chunkedMsg = new HttpInputMessage() {
            @Override public InputStream getBody() {
                return new FilterInputStream(new ByteArrayInputStream(huge)) {
                    @Override public int read(byte[] b, int off, int len) throws java.io.IOException {
                        int n = super.read(b, off, len);
                        if (n > 0) readCount.addAndGet(n);
                        return n;
                    }
                    @Override public int read() throws java.io.IOException {
                        int v = super.read();
                        if (v != -1) readCount.incrementAndGet();
                        return v;
                    }
                };
            }
            @Override public HttpHeaders getHeaders() {
                return new HttpHeaders();
            }
        };
        var param = new MethodParameter(AuthController.class.getMethod("register", RegisterRequest.class), 0);
        var ex = assertThrows(BusinessException.class,
                () -> advice.beforeBodyRead(chunkedMsg, param, RegisterRequest.class, null));
        assertEquals("PAYLOAD_TOO_LARGE", ex.code());
        assertTrue(readCount.get() <= 16 * 1024 + 4096,
                "Stream read must abort early once limit is exceeded, read=" + readCount.get());

        // Strict JSON validation still rejects unknown field, trailing tokens, and coerced numbers
        http.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fullName\":\"A\",\"email\":\"a@example.com\",\"phone\":\"0900000001\",\"password\":\"Password123!\",\"confirmPassword\":\"Password123!\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isBadRequest());
        http.perform(post("/api/auth/token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"a@example.com\",\"password\":\"Password123!\"} {}"))
                .andExpect(status().isBadRequest());
        http.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fullName\":123,\"email\":\"a@example.com\",\"phone\":\"0900000001\",\"password\":\"Password123!\",\"confirmPassword\":\"Password123!\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void databaseExceptionsMapAccuratelyWithoutLeakingSqlOrSecrets() throws Exception {
        String registerBody = """
                {"fullName":"A","email":"a@example.com","phone":"0900000001","password":"Password123!","confirmPassword":"Password123!"}
                """;

        // 1. CHECK constraint 3819 via JpaSystemException -> 409 CONFLICT
        doThrow(new JpaSystemException(
                new GenericJDBCException("could not execute statement",
                        new SQLException("Check constraint 'chk_users_role' is violated.", "HY000", 3819))))
                .when(registerService).register(any());
        http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("chk_users_role"))));

        // 2. Data truncation 1406 / 22001 -> 400 VALIDATION_ERROR (not 409)
        doThrow(new DataIntegrityViolationException(
                "could not execute statement",
                new SQLException("Data truncation: Data too long for column 'full_name' at row 1", "22001", 1406)))
                .when(registerService).register(any());
        http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("full_name"))));

        // 3. Numeric overflow 1264 / 22003 -> 400 VALIDATION_ERROR
        doThrow(new DataIntegrityViolationException(
                "could not execute statement",
                new SQLException("Out of range value for column 'price' at row 1", "22003", 1264)))
                .when(registerService).register(any());
        http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // 4. Deadlock 1213 wrapped in AccountPersistenceException -> 409 CONCURRENT_UPDATE
        doThrow(new AccountPersistenceException(
                new SQLException("Deadlock found when trying to get lock; try restarting transaction", "40001", 1213)))
                .when(registerService).register(any());
        http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_UPDATE"));

        // 5. Foreign key violation 1452 -> 409 CONFLICT
        doThrow(new DataIntegrityViolationException(
                "could not execute statement",
                new SQLException("Cannot add or update a child row: a foreign key constraint fails", "23000", 1452)))
                .when(registerService).register(any());
        http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        // 6. Genuine internal SQL error (1045 access denied) -> 500 INTERNAL_ERROR without leaking secrets
        doThrow(new AccountPersistenceException(
                new SQLException("Access denied for user 'root'@'localhost' password='top-secret'", "28000", 1045)))
                .when(registerService).register(any());
        http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("top-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Access denied"))));
    }

    private static byte[] buildRegisterJsonOfSize(int exactBytes) {
        String prefix = "{\"fullName\":\"Nguyen Van A\",\"email\":\"a@example.com\",\"phone\":\"0900000001\","
                + "\"password\":\"Password123!\",\"confirmPassword\":\"Password123!\"";
        int paddingNeeded = exactBytes - prefix.getBytes(StandardCharsets.UTF_8).length - 1;
        return (prefix + " ".repeat(Math.max(0, paddingNeeded)) + "}").getBytes(StandardCharsets.UTF_8);
    }
}
