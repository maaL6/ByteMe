package org.example.platform.config;

import com.nimbusds.jose.jwk.RSAKey;
import org.example.platform.security.BCryptPasswordHasher;
import org.example.platform.security.LocalRsaTokenIssuer;
import org.example.platform.security.LoginRateLimiter;
import org.example.service.PasswordHasher;
import org.example.service.TokenIssuer;
import org.example.shared.api.Role;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;

@Configuration
public class AdapterConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    PasswordHasher passwordHasher() {
        return new BCryptPasswordHasher();
    }

    @Bean
    RSAKey rsaKey(
            @Value("${auth.private-key-file}") String privateFile,
            @Value("${auth.public-key-file}") String publicFile) throws Exception {
        KeyFactory factory = KeyFactory.getInstance("RSA");
        RSAPublicKey publicKey = (RSAPublicKey) factory.generatePublic(new X509EncodedKeySpec(pem(publicFile)));
        RSAPrivateKey privateKey = (RSAPrivateKey) factory.generatePrivate(new PKCS8EncodedKeySpec(pem(privateFile)));
        if (!publicKey.getModulus().equals(privateKey.getModulus())) {
            throw new IllegalArgumentException("Cặp khóa RSA không khớp");
        }
        return new RSAKey.Builder(publicKey).privateKey(privateKey).build();
    }

    @Bean
    TokenIssuer tokenIssuer(RSAKey key, Clock clock, @Value("${auth.ttl-seconds}") long ttl) {
        return new LocalRsaTokenIssuer(key, clock, ttl);
    }

    @Bean
    JwtDecoder jwtDecoder(RSAKey key, Clock clock) throws Exception {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey())
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(jwt -> validateJwt(jwt, clock));
        return decoder;
    }

    @Bean
    LoginRateLimiter loginRateLimiter(
            Clock clock,
            @Value("${auth.login.email-limit}") int email,
            @Value("${auth.login.ip-limit}") int ip,
            @Value("${auth.register.ip-limit:30}") int registerIp,
            @Value("${auth.login.window-seconds}") long window) {
        return new LoginRateLimiter(clock, email, ip, registerIp, window);
    }

    private static OAuth2TokenValidatorResult validateJwt(Jwt jwt, Clock clock) {
        try {
            Instant issued = jwt.getIssuedAt();
            Instant expiry = jwt.getExpiresAt();
            Instant notBefore = jwt.getNotBefore();
            Instant now = clock.instant();
            String subject = jwt.getSubject();
            if (issued == null
                    || expiry == null
                    || issued.isAfter(now)
                    || !expiry.isAfter(issued)
                    || !now.isBefore(expiry)
                    || subject == null
                    || subject.isBlank()
                    || !LocalRsaTokenIssuer.ISSUER.equals(jwt.getClaimAsString("iss"))
                    || !jwt.getAudience().contains(LocalRsaTokenIssuer.AUDIENCE)
                    || (notBefore != null && now.isBefore(notBefore))) {
                throw new IllegalArgumentException();
            }
            Role.valueOf(jwt.getClaimAsString("role"));
            return OAuth2TokenValidatorResult.success();
        } catch (RuntimeException ex) {
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "JWT không hợp lệ", null));
        }
    }

    private static byte[] pem(String file) throws Exception {
        String encoded = Files.readString(Path.of(file))
                .replaceAll("-----[^\\n]+-----", "")
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(encoded);
    }
}
