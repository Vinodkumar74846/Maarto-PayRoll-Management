package maarto;

import static maarto.Check.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.security.GeneralSecurityException;
import java.security.Security;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.Encoding;
import nl.martijndwars.webpush.PushService;
import nl.martijndwars.webpush.Subscription;
import nl.martijndwars.webpush.Utils;
import org.apache.http.HttpResponse;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.jose4j.lang.JoseException;
import org.springframework.scheduling.annotation.Async;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

record PushRegistration(
  @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 2048) String endpoint,
  @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 200) String p256dh,
  @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 100) String auth
) {}

record PushEndpoint(
  @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 2048) String endpoint
) {}

record PushStatus(boolean supported, boolean subscribed, String publicKey) {}

record PayslipPublished(long accountId) {}

record BrowserPush(String title, String body, String url) {}
record PhoneResult(String state, String reason) {}

@Service
class PushNotifications {

  private static final Set<String> PUSH_HOSTS = Set.of(
    "fcm.googleapis.com",
    "push.services.mozilla.com",
    "updates.push.services.mozilla.com",
    "web.push.apple.com",
    "notify.windows.com"
  );
  private final Accounts accounts;
  private final PushSubscriptions subscriptions;
  private final ObjectMapper json;
  private final String publicKey;
  private final PushService push;

  static void ensureCryptoProvider() {
    if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
      Security.addProvider(new BouncyCastleProvider());
    }
  }

  PushNotifications(
    Accounts accounts,
    PushSubscriptions subscriptions,
    ObjectMapper json,
    BrowserKeys keys,
    @Value("${app.push.auto-keys:false}") boolean autoKeys,
    @Value("${app.push.vapid-public-key:}") String publicKey,
    @Value("${app.push.vapid-private-key:}") String privateKey,
    @Value("${app.push.subject:mailto:admin@maarto.com}") String subject
  ) throws GeneralSecurityException {
    this.accounts = accounts;
    this.subscriptions = subscriptions;
    this.json = json;
    if (autoKeys && publicKey.isBlank() && privateKey.isBlank()) {
      ensureCryptoProvider();
      try {
        var pair = keys.load();
        publicKey = pair[0];
        privateKey = pair[1];
      } catch (IllegalStateException ex) {
        org.slf4j.LoggerFactory.getLogger(PushNotifications.class).error("Cannot unlock Web Push keys. Check JWT_SECRET or supply VAPID keys.");
      }
    }
    this.publicKey = publicKey.strip();
    String privateValue = privateKey.strip();
    if (this.publicKey.isEmpty() != privateValue.isEmpty()) {
      throw new IllegalStateException("Configure both VAPID public and private keys");
    }
    if (this.publicKey.isEmpty()) {
      push = null;
    } else {
      ensureCryptoProvider();
      push = new PushService(this.publicKey, privateValue, subject);
    }
  }

  boolean available() { return push != null; }

  boolean registered(String endpoint) {
    return subscriptions.findByAccountIdAndEndpoint(current(), endpoint).isPresent();
  }

  static PhoneResult result(int status) {
    if (status >= 200 && status < 300) return new PhoneResult("Sent", null);
    String reason = switch (status) {
      case 404, 410 -> "Subscription expired. Turn notifications on again.";
      case 401, 403 -> "Push authorization rejected. Reconnect this device.";
      case 413 -> "Message exceeds the provider size limit.";
      case 429 -> "Provider rate limit reached.";
      default -> "Provider rejected the request.";
    };
    return new PhoneResult(status == 429 || status >= 500 ? "Queued" : "Failed", "HTTP " + status + " · " + reason);
  }

  PhoneResult scheduled(long deviceId, long accountId, String title, String body, boolean birthday, int ttl) {
    var device = subscriptions.findById(deviceId).orElse(null);
    if (push == null || ttl <= 0 || device == null ||
        subscriptions.findByAccountIdAndEndpoint(accountId, device.endpoint).isEmpty())
      return new PhoneResult("Failed", ttl <= 0 ? "Delivery window ended." : "Device unavailable. Reconnect notifications.");
    try {
      var data = json.writeValueAsBytes(new BrowserPush(title, shorten(body), birthday ? "/" : "/notifications"));
      var request = new Notification(device.endpoint, Utils.loadPublicKey(device.p256dh),
        Base64.getUrlDecoder().decode(device.auth), data, ttl);
      int status = push.send(request, Encoding.AES128GCM).getStatusLine().getStatusCode();
      if (status == 404 || status == 410) subscriptions.delete(device);
      return result(status);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      return new PhoneResult("Queued", "Delivery interrupted.");
    } catch (IOException | ExecutionException ex) {
      return new PhoneResult("Queued", "Push provider connection failed.");
    } catch (GeneralSecurityException | JoseException | IllegalArgumentException ex) {
      return new PhoneResult("Failed", "Could not prepare secure notification. Reconnect this device.");
    }
  }

  static void validateEndpoint(String endpoint) {
    try {
      URI uri = URI.create(endpoint);
      require(
        uri.isAbsolute() &&
          "https".equalsIgnoreCase(uri.getScheme()) &&
          uri.getHost() != null &&
          PUSH_HOSTS.contains(uri.getHost().toLowerCase(java.util.Locale.ROOT)) &&
          (uri.getPort() == -1 || uri.getPort() == 443) &&
          uri.getUserInfo() == null &&
          uri.getQuery() == null &&
          uri.getFragment() == null,
        "Unsupported push provider endpoint"
      );
    } catch (IllegalArgumentException ex) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid push provider endpoint");
    }
  }

  @Transactional(readOnly = true)
  PushStatus status() {
    long owner = current();
    return new PushStatus(push != null, subscriptions.countByAccountId(owner) > 0, push == null ? "" : publicKey);
  }

  @Transactional
  void subscribe(PushRegistration input) {
    if (push == null) throw new ResponseStatusException(
      HttpStatus.SERVICE_UNAVAILABLE,
      "Push notifications are not configured"
    );
    validateEndpoint(input.endpoint());
    try {
      require(
        Base64.getUrlDecoder().decode(input.p256dh()).length == 65 &&
          Base64.getUrlDecoder().decode(input.auth()).length == 16,
        "Invalid push subscription keys"
      );
      Utils.loadPublicKey(input.p256dh());
    } catch (IllegalArgumentException | GeneralSecurityException ex) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid push subscription keys");
    }
    long owner = current();
    var account = found(accounts.findById(owner));
    var subscription = subscriptions.findByEndpoint(input.endpoint()).orElseGet(PushSubscription::new);
    boolean newDevice = subscription.id == null || !subscription.account.id.equals(owner);
    if (newDevice && subscriptions.countByAccountId(owner) >= 10) throw new ResponseStatusException(
      HttpStatus.TOO_MANY_REQUESTS,
      "Remove a notification device before adding another"
    );
    subscription.account = account;
    subscription.endpoint = input.endpoint();
    subscription.p256dh = input.p256dh();
    subscription.auth = input.auth();
    subscriptions.save(subscription);
  }

  @Transactional
  void unsubscribe(PushEndpoint input) {
    subscriptions.deleteByAccountIdAndEndpoint(current(), input.endpoint());
  }

  @Async
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  public void onPayslipPublished(PayslipPublished event) {
    deliver(
      event.accountId(),
      "Maarto Payroll",
      "A new payslip is available. Sign in to view it.",
      "/payslips"
    );
  }

  @Async
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  public void onAnnouncementPushed(AnnouncementPushed event) {
    deliver(event.accountId(), event.title(), event.body(), "/notifications");
  }

  private void deliver(long accountId, String title, String body, String url) {
    if (push == null || accounts.findById(accountId).filter(account -> account.enabled).isEmpty()) return;
    List<PushSubscription> devices = subscriptions.findByAccountId(accountId);
    byte[] payload;
    try {
      payload = json.writeValueAsBytes(new BrowserPush(title, shorten(body), url));
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException("Could not encode a browser notification", ex);
    }
    for (var device : devices) {
      try {
        var notification = new Notification(
          device.endpoint,
          Utils.loadPublicKey(device.p256dh),
          Base64.getUrlDecoder().decode(device.auth),
          payload,
          86400
        );
        HttpResponse response = push.send(notification, Encoding.AES128GCM);
        int status = response.getStatusLine().getStatusCode();
        if (status == 404 || status == 410) {
          subscriptions.delete(device);
        } else if (status < 200 || status >= 300) {
          org.slf4j.LoggerFactory.getLogger(PushNotifications.class)
            .warn("Push provider rejected a notification with HTTP {}", status);
        }
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
        org.slf4j.LoggerFactory.getLogger(PushNotifications.class).warn("Browser push delivery was interrupted");
        return;
      } catch (GeneralSecurityException | IOException | JoseException | ExecutionException ex) {
        org.slf4j.LoggerFactory.getLogger(PushNotifications.class).warn("Browser push delivery failed");
      }
    }
  }

  private static String shorten(String body) {
    int points = body.codePointCount(0, body.length());
    if (points <= 300) return body;
    return body.substring(0, body.offsetByCodePoints(0, 299)) + "…";
  }
}

@RestController
@Validated
@RequestMapping({ "/api/v1/notifications", "/api/v1/employee/notifications" })
@PreAuthorize("hasAnyRole('ADMIN','EMPLOYEE')")
class EmployeeNotificationsApi {

  private final PushNotifications notifications;

  private final org.springframework.jdbc.core.JdbcTemplate db;

  EmployeeNotificationsApi(PushNotifications notifications, org.springframework.jdbc.core.JdbcTemplate db) {
    this.notifications = notifications;
    this.db = db;
  }

  @PostMapping("/test-device")
  PhoneResult testDevice(@jakarta.validation.Valid @RequestBody PushEndpoint input) {
    long owner = current();
    var ids = db.queryForList("select id from push_subscriptions where account_id=? and endpoint=?",
      Long.class, owner, input.endpoint());
    if (ids.isEmpty()) return new PhoneResult("Failed", "Turn notifications on for this device first.");
    long id = ids.getFirst(), now = System.currentTimeMillis();
    if (db.update("update push_subscriptions set last_test_ms=? where id=? and account_id=? and (last_test_ms is null or last_test_ms<?)",
      now, id, owner, now-30000) == 0) return new PhoneResult("Failed", "Wait 30 seconds before testing again.");
    return notifications.scheduled(id, owner, "Maarto Payroll", "Notifications are working on this device.", false, 120);
  }

  @GetMapping
  PushStatus status() {
    return notifications.status();
  }

  @PostMapping("/subscription")
  void subscribe(@jakarta.validation.Valid @RequestBody PushRegistration input) {
    notifications.subscribe(input);
  }

  @PostMapping("/registered")
  boolean registered(@jakarta.validation.Valid @RequestBody PushEndpoint input) {
    return notifications.registered(input.endpoint());
  }

  @DeleteMapping("/subscription")
  void unsubscribe(@jakarta.validation.Valid @RequestBody PushEndpoint input) {
    notifications.unsubscribe(input);
  }
}
