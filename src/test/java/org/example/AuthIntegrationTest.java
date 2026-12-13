package org.example;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.example.dto.*;
import org.example.entity.*;
import org.example.repository.*;
import org.example.service.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@org.springframework.test.context.ActiveProfiles("test")
@org.springframework.context.annotation.Import(AuthIntegrationTest.OtherModuleController.class)
@SpringBootTest @AutoConfigureMockMvc(print=MockMvcPrint.NONE) @Testcontainers
class AuthIntegrationTest {
    @Container static final MySQLContainer<?> MYSQL=new MySQLContainer<>("mysql:8.4")
        .withDatabaseName("auth_integration").withInitScript("db/schema.sql");
    @DynamicPropertySource static void config(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",MYSQL::getJdbcUrl);r.add("spring.datasource.username",MYSQL::getUsername);
        r.add("spring.datasource.password",MYSQL::getPassword);
        TestAuthKeys.register(r);
    }
    @Autowired MockMvc http;@Autowired ObjectMapper json;@Autowired JdbcTemplate db;
    @Autowired JwtDecoder decoder;@Autowired AccountRepository repository;@Autowired PasswordHasher passwords;
    static boolean seeded;
    @BeforeEach void seed() {
        if(!seeded) { new ResourceDatabasePopulator(new ClassPathResource("db/seed.sql")).execute(Objects.requireNonNull(db.getDataSource()));seeded=true; }
    }
    Map<String,Object> registration(String email,String phone) {
        return new LinkedHashMap<>(Map.of("fullName","  Khách tổng hợp  ","email",email,"phone",phone,
                                      "password","Sample-Test-Password","confirmPassword","Sample-Test-Password"));
    }
    org.springframework.test.web.servlet.MvcResult send(String path,Map<String,Object> body,int expected) throws Exception {
        var result=http.perform(post(path).contentType("application/json").content(json.writeValueAsBytes(body))).andReturn();
        assertEquals(expected,result.getResponse().getStatus());assertEquals("no-store",result.getResponse().getHeader("Cache-Control"));
        return result;
    }
    @Test void registerThenLoginAgainstRealMysql() throws Exception {
        var created=send("/api/auth/register",registration("  NEW@integration.example  ","0911111101"),201);
        var account=json.readTree(created.getResponse().getContentAsString());
        assertEquals("new@integration.example",account.path("email").asText());assertEquals("CUSTOMER",account.path("role").asText());
        assertEquals("ACTIVE",account.path("status").asText());assertFalse(account.has("passwordHash"));assertFalse(account.has("password"));
        String hash=db.queryForObject("SELECT password_hash FROM users WHERE email=?",String.class,"new@integration.example");
        assertTrue(passwords.matches("Sample-Test-Password",hash));
        var response=send("/api/auth/token",Map.of("email","NEW@integration.example","password","Sample-Test-Password"),200);
        var payload=json.readTree(response.getResponse().getContentAsString());
        assertEquals(5400,payload.path("expiresIn").asLong());
        var jwt=decoder.decode(payload.path("accessToken").asText());
        assertEquals(account.path("id").asText(),jwt.getSubject());assertEquals("CUSTOMER",jwt.getClaimAsString("role"));
        assertEquals(5400,jwt.getExpiresAt().getEpochSecond()-jwt.getIssuedAt().getEpochSecond());
    }
    @Test void seedRolesAndAccountStatuses() throws Exception {
        for(long id:new long[]{1,2,4}) {
            String email=db.queryForObject("SELECT email FROM users WHERE id=?",String.class,id);
            var response=send("/api/auth/token",Map.of("email",email,"password","ByteMeDemo!2026"),200);
            var body=json.readTree(response.getResponse().getContentAsString());
            assertEquals(Long.toString(id),decoder.decode(body.path("accessToken").asText()).getSubject());
            assertEquals(db.queryForObject("SELECT role FROM users WHERE id=?",String.class,id),body.path("user").path("role").asText());
        }
        for(long id:new long[]{7,8}) {
            String email=db.queryForObject("SELECT email FROM users WHERE id=?",String.class,id);
            send("/api/auth/token",Map.of("email",email,"password","wrong"),401);
            send("/api/auth/token",Map.of("email",email,"password","ByteMeDemo!2026"),403);
        }
        send("/api/auth/token",Map.of("email","missing@integration.example","password","wrong"),401);
    }
    @Test void validationDoesNotCreatePrivilegedOrMalformedAccounts() throws Exception {
        var request=registration("validation@integration.example","0911111102");
        request.put("role","ADMIN");send("/api/auth/register",request,400);request.remove("role");
        request.put("fullName",123);send("/api/auth/register",request,400);request.put("fullName","valid");
        request.put("confirmPassword","different");send("/api/auth/register",request,400);
        request.put("password","ế".repeat(25));request.put("confirmPassword","ế".repeat(25));send("/api/auth/register",request,400);
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM users WHERE email=?",Integer.class,"validation@integration.example"));
        assertEquals(400,http.perform(post("/api/auth/register").contentType("application/json").content("{bad")).andReturn().getResponse().getStatus());
        var unsupported=http.perform(post("/api/auth/register").contentType("text/plain").content("test")).andReturn().getResponse();
        assertEquals(415,unsupported.getStatus());
        assertEquals("UNSUPPORTED_MEDIA_TYPE",json.readTree(unsupported.getContentAsString()).path("code").asText());
        assertEquals("no-store",unsupported.getHeader("Cache-Control"));
    }
    @Test void duplicateEmailAndPhoneAre409() throws Exception {
        send("/api/auth/register",registration("duplicate@integration.example","0911111103"),201);
        send("/api/auth/register",registration("DUPLICATE@integration.example","0911111104"),409);
        send("/api/auth/register",registration("other@integration.example","0911111103"),409);
    }
    @Test void databaseUniqueProtectsConcurrentInserts() throws Exception {
        var input=new NewCustomer("Race sample","race@integration.example","0911111105",passwords.hash("Sample-Test-Password"));
        var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            Callable<Boolean> insert=()->{gate.await();try { repository.createCustomer(input);return true; }catch(DuplicateAccountException e) { return false; }};
            var a=pool.submit(insert);var b=pool.submit(insert);gate.countDown();
            assertNotEquals(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS));
        }
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM users WHERE email=?",Integer.class,input.email()));
    }
    @Test void loginEmailQuotaAndPublicBearerBehaviour() throws Exception {
        for(int i=0;i<10;i++)send("/api/auth/token",Map.of("email","quota@integration.example","password","wrong"),401);
        var limited=send("/api/auth/token",Map.of("email","quota@integration.example","password","wrong"),429);
        assertTrue(Long.parseLong(limited.getResponse().getHeader("Retry-After"))>0);
        var body=registration("public@integration.example","0911111106");
        assertEquals(201,http.perform(post("/api/auth/register").header("Authorization","Bearer broken")
            .contentType("application/json").content(json.writeValueAsBytes(body))).andReturn().getResponse().getStatus());
    }
    @Test void protectedUnknownRouteRejectsInvalidJwt() throws Exception {
        assertEquals(401,http.perform(get("/api/cart")).andReturn().getResponse().getStatus());
        assertEquals(401,http.perform(get("/api/cart").header("Authorization","Bearer broken")).andReturn().getResponse().getStatus());
    }
    @Autowired TokenIssuer tokens;
    @org.springframework.web.bind.annotation.RestController
    static class OtherModuleController {
        @Autowired EntityManager entityManager;
        @Autowired TransactionTemplate tx;
        record Input(String value) {}
        @org.springframework.web.bind.annotation.PostMapping("/scope-check/echo")
        Input echo(@org.springframework.web.bind.annotation.RequestBody Input input) { return input; }
        @org.springframework.web.bind.annotation.GetMapping("/scope-check/error")
        String fail() { throw new IllegalStateException("synthetic module error"); }
        @org.springframework.web.bind.annotation.PostMapping("/scope-check/db/check-violation")
        void triggerCheck() {
            tx.executeWithoutResult(status -> entityManager.createNativeQuery(
                    "UPDATE foods SET price = -1.00 WHERE id = 1").executeUpdate());
        }
        @org.springframework.web.bind.annotation.PostMapping("/scope-check/db/truncation")
        void triggerTruncation() {
            tx.executeWithoutResult(status -> entityManager.createNativeQuery(
                    "UPDATE foods SET name = :name WHERE id = 1")
                    .setParameter("name", "x".repeat(200)).executeUpdate());
        }
        @org.springframework.web.bind.annotation.PostMapping("/scope-check/db/overflow")
        void triggerOverflow() {
            tx.executeWithoutResult(status -> entityManager.createNativeQuery(
                    "UPDATE foods SET stock_quantity = 99999999999 WHERE id = 1").executeUpdate());
        }
    }
    @Test void strictJsonIsLimitedToAuthButErrorBodyIsShared() throws Exception {
        String token=tokens.issue(new org.example.shared.api.AuthenticatedUser("scope-user",
                org.example.shared.api.Role.CUSTOMER)).value();
        assertEquals(200,http.perform(post("/scope-check/echo").header("Authorization","Bearer "+token)
                .contentType("application/json").content("{\"value\":123,\"extra\":true}"))
                .andReturn().getResponse().getStatus());
        var failed=http.perform(get("/scope-check/error").header("Authorization","Bearer "+token)).andReturn().getResponse();
        assertEquals(500,failed.getStatus());
        assertEquals("INTERNAL_ERROR",json.readTree(failed.getContentAsString()).path("code").asText());
        assertEquals(400,http.perform(post("/api/auth/token").contentType("application/json")
                .content("{\"email\":\"valid@scope.example\",\"password\":\"x\"} {}"))
                .andReturn().getResponse().getStatus());
    }

    @Test void registerSpamFromIsolatedIpReturns429WithoutBreakingLoginOrJwt() throws Exception {
        String attackerIp = "198.51.100.77";
        var firstAccount = registration("spam-init@integration.example", "0911111201");
        var firstRes = http.perform(post("/api/auth/register")
                .with(req -> { req.setRemoteAddr(attackerIp); return req; })
                .contentType("application/json").content(json.writeValueAsBytes(firstAccount)))
                .andReturn().getResponse();
        assertEquals(201, firstRes.getStatus());

        var badAttempt = registration("spam@integration.example", "0911111202");
        badAttempt.put("confirmPassword", "Different-Password");
        for (int i = 1; i < 30; i++) {
            var res = http.perform(post("/api/auth/register")
                    .with(req -> { req.setRemoteAddr(attackerIp); return req; })
                    .contentType("application/json").content(json.writeValueAsBytes(badAttempt)))
                    .andReturn().getResponse();
            assertEquals(400, res.getStatus(), "Expected 400 before quota exhausted at attempt " + i);
        }

        var blocked = http.perform(post("/api/auth/register")
                .with(req -> { req.setRemoteAddr(attackerIp); return req; })
                .contentType("application/json").content(json.writeValueAsBytes(firstAccount)))
                .andReturn().getResponse();
        assertEquals(429, blocked.getStatus());
        assertEquals("no-store", blocked.getHeader("Cache-Control"));
        assertTrue(Long.parseLong(Objects.requireNonNull(blocked.getHeader("Retry-After"))) > 0);
        assertEquals("REGISTER_RATE_LIMITED", json.readTree(blocked.getContentAsString()).path("code").asText());
        assertFalse(blocked.getContentAsString().contains("Sample-Test-Password"));

        // Login from the same IP and protected JWT route continue working normally
        var loginRes = http.perform(post("/api/auth/token")
                .with(req -> { req.setRemoteAddr(attackerIp); return req; })
                .contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("email", "spam-init@integration.example", "password", "Sample-Test-Password"))))
                .andReturn().getResponse();
        assertEquals(200, loginRes.getStatus());
        String jwt = json.readTree(loginRes.getContentAsString()).path("accessToken").asText();
        assertEquals(200, http.perform(get("/api/cart").header("Authorization", "Bearer " + jwt))
                .andReturn().getResponse().getStatus());
    }

    @Test void oversizedAuthBodyRejectedWith413WhileBoundaryPassesAndRealMysqlErrorsMapProperly() throws Exception {
        String boundaryIp = "198.51.100.88";
        byte[] boundaryPayload = buildRegisterPayloadOfBytes("boundary@integration.example", "0911111299", 16 * 1024);
        assertEquals(16 * 1024, boundaryPayload.length);
        var boundaryRes = http.perform(post("/api/auth/register")
                .with(req -> { req.setRemoteAddr(boundaryIp); return req; })
                .contentType("application/json").content(boundaryPayload))
                .andReturn().getResponse();
        assertEquals(201, boundaryRes.getStatus());

        byte[] oversizedPayload = buildRegisterPayloadOfBytes("oversize@integration.example", "0911111298", 16 * 1024 + 1);
        for (String endpoint : List.of("/api/auth/register", "/api/auth/token")) {
            var tooLarge = http.perform(post(endpoint)
                    .with(req -> { req.setRemoteAddr(boundaryIp); return req; })
                    .contentType("application/json").content(oversizedPayload))
                    .andReturn().getResponse();
            assertEquals(413, tooLarge.getStatus());
            assertEquals("no-store", tooLarge.getHeader("Cache-Control"));
            assertEquals("PAYLOAD_TOO_LARGE", json.readTree(tooLarge.getContentAsString()).path("code").asText());
        }

        String token = tokens.issue(new org.example.shared.api.AuthenticatedUser("scope-user",
                org.example.shared.api.Role.CUSTOMER)).value();

        var checkRes = http.perform(post("/scope-check/db/check-violation")
                .header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(409, checkRes.getStatus());
        assertEquals("CONFLICT", json.readTree(checkRes.getContentAsString()).path("code").asText());
        assertFalse(checkRes.getContentAsString().contains("chk_foods_price"));

        var truncRes = http.perform(post("/scope-check/db/truncation")
                .header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(400, truncRes.getStatus());
        assertEquals("VALIDATION_ERROR", json.readTree(truncRes.getContentAsString()).path("code").asText());
        assertFalse(truncRes.getContentAsString().contains("Data too long"));

        var overflowRes = http.perform(post("/scope-check/db/overflow")
                .header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(400, overflowRes.getStatus());
        assertEquals("VALIDATION_ERROR", json.readTree(overflowRes.getContentAsString()).path("code").asText());
    }

    private byte[] buildRegisterPayloadOfBytes(String email, String phone, int exactBytes) throws Exception {
        String base = json.writeValueAsString(registration(email, phone));
        String withoutClose = base.substring(0, base.length() - 1);
        int padding = exactBytes - withoutClose.getBytes(StandardCharsets.UTF_8).length - 1;
        return (withoutClose + " ".repeat(Math.max(0, padding)) + "}").getBytes(StandardCharsets.UTF_8);
    }
}
