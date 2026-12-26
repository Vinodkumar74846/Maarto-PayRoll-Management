package maarto;

import static java.math.BigDecimal.*;
import static maarto.Check.*;

import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import jakarta.persistence.*;
import jakarta.validation.*;
import jakarta.validation.constraints.*;
import java.io.*;
import java.math.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.*;
import org.springframework.mail.*;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.stereotype.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.server.ResponseStatusException;

@org.springframework.context.annotation.Configuration
@EnableMethodSecurity
@EnableAsync
@EnableScheduling
@io.swagger.v3.oas.annotations.security.SecurityScheme(
  name = "bearer",
  type = SecuritySchemeType.HTTP,
  scheme = "bearer",
  bearerFormat = "JWT"
)
@io.swagger.v3.oas.annotations.OpenAPIDefinition(
  security = @io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearer")
)
class Security {

  @Bean
  BCryptPasswordEncoder encoder() {
    return new BCryptPasswordEncoder(12);
  }

  @Bean
  SecretKeySpec key(@Value("${app.key}") String secret) {
    if (secret.length() < 32) throw new IllegalStateException("JWT_SECRET must have 32 or more characters");
    return new SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256");
  }

  @Bean
  JwtEncoder signer(SecretKeySpec key) {
    return new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<>(key));
  }

  @Bean
  SecurityFilterChain chain(
    HttpSecurity http,
    SecretKeySpec key,
    Accounts accounts,
    @Value("${app.origin}") String origin
  ) throws Exception {
    var decoder = NimbusJwtDecoder.withSecretKey(key).build();
    var converter = new JwtAuthenticationConverter();
    converter.setJwtGrantedAuthoritiesConverter(jwt -> {
      var a = accounts.findById(Long.valueOf(jwt.getSubject()));
      if (
        a.isEmpty() || !a.get().enabled || a.get().epoch != ((Number) jwt.getClaim("epoch")).intValue()
      ) throw new org.springframework.security.oauth2.server.resource.InvalidBearerTokenException(
        "Expired session"
      );
      return List.of(new SimpleGrantedAuthority("ROLE_" + jwt.getClaimAsString("role")));
    });
    var cors = new CorsConfiguration();
    cors.setAllowedOrigins(List.of(origin));
    cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
    cors.setAllowedHeaders(List.of("Authorization", "Content-Type"));
    org.springframework.security.web.AuthenticationEntryPoint denied = (req, res, ex) -> {
      res.setStatus(401);
      res.setContentType("application/json");
      res.getWriter().write("{\"status\":401,\"message\":\"Sign in required\"}");
    };
    return http
      .csrf(c -> c.disable())
      .cors(c -> c.configurationSource(r -> cors))
      .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
      .authorizeHttpRequests(r ->
        r
          .requestMatchers(WebPages.PATHS).permitAll()
          .requestMatchers(
            "/index.html", "/assets/**", "/icons/**", "/manifest.webmanifest", "/sw.js", "/firebase-messaging-sw.js",
            "/api/v1/auth/**",
            "/actuator/health",
            "/api/health",
            "/swagger-ui/**",
            "/swagger-ui.html",
            "/v3/api-docs/**"
          )
          .permitAll()
          .requestMatchers("/api/v1/notifications/**")
          .hasAnyRole("ADMIN", "EMPLOYEE")
          .requestMatchers("/api/v1/admin/**")
          .hasRole("ADMIN")
          .requestMatchers("/api/v1/employee/**")
          .hasRole("EMPLOYEE")
          .anyRequest()
          .denyAll()
      )
      .exceptionHandling(e ->
        e.authenticationEntryPoint(denied).accessDeniedHandler((req, res, x) -> {
          res.setStatus(403);
          res.setContentType("application/json");
          res.getWriter().write("{\"status\":403,\"message\":\"Access denied\"}");
        })
      )
      .oauth2ResourceServer(o ->
        o.authenticationEntryPoint(denied).jwt(j -> j.decoder(decoder).jwtAuthenticationConverter(converter))
      )
      .build();
  }
}

@Component
class Mailer {

  private final JavaMailSender mail;

  @Value("${app.origin}")
  String origin;

  @Value("${SMTP_USER:noreply@maarto.test}")
  String from;

  Mailer(JavaMailSender mail) {
    this.mail = mail;
  }

  @Async
  public void reset(String email, String token) {
    var message = new SimpleMailMessage();
    message.setTo(email);
    message.setFrom(from);
    message.setSubject("Reset your Maarto password");
    message.setText("Use this link within 15 minutes: " + origin + "/#reset=" + token);
    try {
      mail.send(message);
    } catch (MailException e) {
      org.slf4j.LoggerFactory.getLogger(Mailer.class).warn("Reset email delivery failed");
    }
  }
}

record Login(@Email @NotBlank String email, @NotBlank @Size(max = 72) String password) {}

record Session(String access, String refresh, String role) {}

record Secret(@NotBlank String token, String password) {}

record EmailInput(@NotBlank @Email String email) {}

record PasswordChange(
  @NotBlank @Size(max = 72) String currentPassword,
  @NotBlank @Size(min = 5, max = 72) String newPassword,
  String phone, String pin
) {}

record PasswordReset(@NotBlank String token, @NotBlank @Size(min=5,max=72) String password, String phone, String pin) {}

@Service
@Transactional
class IdentityService {

  private final Accounts accounts;
  private final Tokens tokens;
  private final BCryptPasswordEncoder bcrypt;
  private final JwtEncoder signer;
  private final Ledger ledger;
  private final Mailer mail;
  private final SecureRandom random = new SecureRandom();
  private final String dummy;

  IdentityService(
    Accounts accounts,
    Tokens tokens,
    BCryptPasswordEncoder bcrypt,
    JwtEncoder signer,
    Ledger ledger,
    Mailer mail
  ) {
    this.accounts = accounts;
    this.tokens = tokens;
    this.bcrypt = bcrypt;
    this.signer = signer;
    this.ledger = ledger;
    this.mail = mail;
    dummy = bcrypt.encode(UUID.randomUUID().toString());
  }

  void bootstrap(String email, String password) {
    if (
      ledger
        .db()
        .createQuery("select count(a) from Account a where a.role.label='ADMIN'", Long.class)
        .getSingleResult() == 0
    ) create(email, password, 1);
  }

  String hash(String p) {
    require(
      p != null && p.length() >= 5 && p.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 72,
      "Password needs at least 5 characters and at most 72 bytes"
    );
    return bcrypt.encode(p);
  }

  Account create(String email, String password, long role) {
    var a = new Account();
    a.email = email.strip().toLowerCase(Locale.ROOT);
    a.hash = hash(password);
    a.role = ledger.db().find(Role.class, role);
    return accounts.save(a);
  }

  void changePassword(Account account, String password) {
    account.hash = hash(password);
    account.failures = 0;
    account.blocked = 0;
    revoke(account);
    ledger.log("Admin changed password for account " + account.id);
  }

  @Value("${ADMIN_CHANGE_VERIFIER:}")
  private String configuredVerifier;
  private static final String DEFAULT_VERIFIER = "$2a$12$TwoMN/6qkUC52OwT3E4pveTrK/EP5JlRux1Xp2cYeehzf15tvcsEe";
  private final Map<Long, ArrayDeque<Long>> verificationAttempts = new ConcurrentHashMap<>();

  private void verifyAdmin(Account account, String phone, String pin) {
    if (!"ADMIN".equals(account.role.label)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    var recent = verificationAttempts.computeIfAbsent(account.id, k -> new ArrayDeque<>());
    synchronized (recent) {
      long now = System.currentTimeMillis();
      while (!recent.isEmpty() && recent.getFirst() <= now - 300000) recent.removeFirst();
      if (recent.size() >= 5) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
        "Too many verification attempts. Try again in five minutes.");
      String verifier = configuredVerifier.isBlank() ? DEFAULT_VERIFIER : configuredVerifier;
      if (phone == null || !phone.matches("[0-9]{10}") || pin == null || !pin.matches("[0-9]{4}") ||
          !bcrypt.matches(phone + ":" + pin, verifier)) {
        recent.addLast(now);
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Incorrect admin phone number or PIN.");
      }
      recent.clear();
    }
  }

  Session changePassword(PasswordChange input) {
    var account = found(accounts.findById(current()));
    if (!bcrypt.matches(input.currentPassword(), account.hash)) throw new ResponseStatusException(
      HttpStatus.BAD_REQUEST,
      "Current password is incorrect"
    );
    verifyAdmin(account, input.phone(), input.pin());
    account.hash = hash(input.newPassword());
    account.failures = 0;
    account.blocked = 0;
    revoke(account);
    ledger.log("Account changed password " + account.id);
    return session(account);
  }

  void migrateDemoAdminCredentials(String oldEmail, String newEmail, String newPassword) {
    var account = accounts.findByEmail(oldEmail).orElse(null);
    if (
      account == null ||
      !account.role.label.equals("ADMIN") ||
      accounts.findByEmail(newEmail.toLowerCase(Locale.ROOT)).isPresent()
    ) return;
    account.email = newEmail.strip().toLowerCase(Locale.ROOT);
    changePassword(account, newPassword);
    ledger.log("Migrated default development administrator credentials");
  }

  void migrateDemoPassword(Account account, String oldPassword, String newPassword) {
    if (bcrypt.matches(oldPassword, account.hash)) changePassword(account, newPassword);
  }

  private String digest(String raw) {
    try {
      return HexFormat.of().formatHex(
        MessageDigest.getInstance("SHA-256").digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      );
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private String issue(Account a, String purpose, int seconds) {
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String raw = HexFormat.of().formatHex(bytes);
    var t = new Token();
    t.account = a;
    t.digest = digest(raw);
    t.purpose = purpose;
    t.expiry = Instant.now().getEpochSecond() + seconds;
    tokens.save(t);
    return raw;
  }

  private Session session(Account a) {
    Instant now = Instant.now();
    var claims = JwtClaimsSet.builder()
      .subject(a.id.toString())
      .issuedAt(now)
      .expiresAt(now.plusSeconds(600))
      .claim("epoch", a.epoch)
      .claim("role", a.role.label)
      .build();
    return new Session(
      signer
        .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
        .getTokenValue(),
      issue(a, "refresh", 604800),
      a.role.label
    );
  }

  private ResponseStatusException invalid() {
    return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required");
  }

  @Transactional(noRollbackFor = ResponseStatusException.class)
  public Session login(Login input) {
    var a = accounts.findByEmail(input.email().toLowerCase(Locale.ROOT)).orElse(null);
    long now = Instant.now().getEpochSecond();
    boolean valid = bcrypt.matches(input.password(), a == null ? dummy : a.hash);
    var rejected = new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
    if (a == null || !a.enabled) throw rejected;
    if (a.blocked > now) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
      "Too many attempts. Try again in " + ((a.blocked - now + 59) / 60) + " minute(s).");
    if (!valid) {
      if (++a.failures >= 5) {
        a.blocked = now + 900;
        a.failures = 0;
      }
      throw rejected;
    }
    a.failures = 0;
    ledger.log("Sign in " + a.id);
    return session(a);
  }

  private Account consume(Secret input, String purpose) {
    Token t = tokens.findByDigestAndPurpose(digest(input.token()), purpose).orElseThrow(this::invalid);
    if (t.expiry <= Instant.now().getEpochSecond() || !t.account.enabled) throw invalid();
    tokens.delete(t);
    tokens.flush();
    return t.account;
  }

  Session rotate(Secret input) {
    return session(consume(input, "refresh"));
  }

  void revoke(Account a) {
    a.epoch++;
    tokens.deleteByAccount(a);
  }

  void logout(Secret input) {
    revoke(consume(input, "refresh"));
  }

  void forgot(String email) {
    accounts
      .findByEmail(email.toLowerCase(Locale.ROOT))
      .filter(a -> a.enabled)
      .ifPresent(a -> mail.reset(a.email, issue(a, "reset", 900)));
  }

  void reset(PasswordReset input) {
    var a = consume(new Secret(input.token(), null), "reset");
    if ("ADMIN".equals(a.role.label)) verifyAdmin(a, input.phone(), input.pin());
    a.hash = hash(input.password());
    a.blocked = 0;
    a.failures = 0;
    revoke(a);
    ledger.log("Password reset " + a.id);
  }
}

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

  private final IdentityService identity;
  private final Map<String, ArrayDeque<Long>> attempts = new ConcurrentHashMap<>();

  AuthController(IdentityService identity) {
    this.identity = identity;
  }

  synchronized void limit(String ip) {
    long now = System.currentTimeMillis();
    attempts.values().removeIf(q -> q.isEmpty() || q.getLast() < now - 60000);
    var q = attempts.computeIfAbsent(ip, k -> new ArrayDeque<>());
    while (!q.isEmpty() && q.getFirst() < now - 60000) q.removeFirst();
    if (q.size() >= 20) throw new ResponseStatusException(
      HttpStatus.TOO_MANY_REQUESTS,
      "Wait one minute before retrying"
    );
    q.add(now);
  }

  @PostMapping("/login")
  Session login(@RequestBody @Valid Login input, jakarta.servlet.http.HttpServletRequest r) {
    limit(r.getRemoteAddr());
    return identity.login(input);
  }

  private static final String COOKIE = "__Host-maarto";

  private ResponseEntity<?> browserSession(Session session) {
    var cookie = ResponseCookie.from(COOKIE, session == null ? "" : session.refresh())
      .path("/").secure(true).httpOnly(true).sameSite("Lax")
      .maxAge(session == null ? 0 : 604800).build();
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
      .header(HttpHeaders.SET_COOKIE, cookie.toString())
      .body(session == null ? null : Map.of("access", session.access(), "role", session.role()));
  }

  // Require a non-simple header for cookie-based requests. Cross-origin forms cannot set it.
  @PostMapping(value = "/browser/login", headers = "X-Maarto=1")
  ResponseEntity<?> browserLogin(@RequestBody @Valid Login input, jakarta.servlet.http.HttpServletRequest r) {
    return browserSession(login(input, r));
  }

  @PostMapping(value = "/browser/refresh", headers = "X-Maarto=1")
  ResponseEntity<?> browserRefresh(@CookieValue(value = COOKIE, required = false) String token) {
    if (token == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required");
    return browserSession(identity.rotate(new Secret(token, null)));
  }

  @PostMapping(value = "/browser/logout", headers = "X-Maarto=1")
  ResponseEntity<?> browserLogout(@CookieValue(value = COOKIE, required = false) String token) {
    if (token != null) {
      try {
        identity.logout(new Secret(token, null));
      } catch (ResponseStatusException e) {
        if (e.getStatusCode().value() != 401) throw e;
      }
    }
    return browserSession(null);
  }

  @PostMapping(value = "/browser/change-password", headers = "X-Maarto=1")
  @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
  ResponseEntity<?> browserChangePassword(@RequestBody @Valid PasswordChange input) {
    limit("password-" + current());
    return browserSession(identity.changePassword(input));
  }

  @PostMapping("/refresh")
  Session refresh(@RequestBody @Valid Secret input) {
    return identity.rotate(input);
  }

  @PostMapping("/logout")
  void logout(@RequestBody @Valid Secret input) {
    identity.logout(input);
  }

  @PostMapping("/forgot-password")
  void forgot(@RequestBody @Valid EmailInput input, jakarta.servlet.http.HttpServletRequest r) {
    limit(r.getRemoteAddr());
    identity.forgot(input.email());
  }

  @PostMapping("/reset-password")
  void reset(@RequestBody @Valid PasswordReset input) {
    identity.reset(input);
  }
}
