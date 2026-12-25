package maarto;

import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.firebase.*;
import com.google.firebase.messaging.*;
import java.nio.file.*;
import java.util.Map;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
class FirebaseDelivery {

  private FirebaseApp app;
  private Map<String, String> config = Map.of();

  FirebaseDelivery(Environment env) {
    String file = env.getProperty("FIREBASE_CREDENTIALS_FILE", "");
    if (file.isBlank()) return;
    try (var input = Files.newInputStream(Path.of(file))) {
      var credentials = ServiceAccountCredentials.fromStream(input);
      var web = Map.of(
        "apiKey",
        env.getRequiredProperty("FIREBASE_WEB_API_KEY"),
        "appId",
        env.getRequiredProperty("FIREBASE_APP_ID"),
        "messagingSenderId",
        env.getRequiredProperty("FIREBASE_SENDER_ID"),
        "projectId",
        credentials.getProjectId(),
        "vapidKey",
        env.getRequiredProperty("FIREBASE_VAPID_PUBLIC_KEY")
      );
      if (
        web.values().stream().anyMatch(String::isBlank)
      ) throw new IllegalArgumentException();
      app = FirebaseApp.initializeApp(
        FirebaseOptions.builder()
          .setCredentials(credentials)
          .setProjectId(credentials.getProjectId())
          .setConnectTimeout(8000)
          .setReadTimeout(15000)
          .build(),
        "payroll"
      );
      config = web;
    } catch (Exception ex) {
      org.slf4j.LoggerFactory.getLogger(getClass()).error(
        "FCM disabled. Check Firebase secret file and web configuration."
      );
    }
  }

  @jakarta.annotation.PreDestroy
  void close() {
    if (app != null) app.delete();
  }

  Map<String, String> config() {
    return config;
  }

  String send(
    String token,
    long occurrence,
    String title,
    String body,
    boolean birthday,
    long ttl
  ) {
    if (app == null || ttl <= 0) return "Failed";
    try {
      var push = WebpushConfig.builder()
        .putHeader("TTL", Long.toString(ttl))
        .putData("title", title)
        .putData("body", body)
        .putData("tag", "maarto-" + occurrence)
        .putData("url", birthday ? "/" : "/notifications")
        .build();
      FirebaseMessaging.getInstance(app).send(
        Message.builder().setToken(token).setWebpushConfig(push).build()
      );
      return "Sent";
    } catch (FirebaseMessagingException ex) {
      var code = ex.getMessagingErrorCode();
      if (
        code == MessagingErrorCode.UNREGISTERED ||
        code == MessagingErrorCode.SENDER_ID_MISMATCH
      ) return "Invalid";
      if (
        code == MessagingErrorCode.UNAVAILABLE ||
        code == MessagingErrorCode.INTERNAL ||
        code == MessagingErrorCode.QUOTA_EXCEEDED ||
        code == null
      ) return "Queued";
      return "Failed";
    } catch (RuntimeException ex) {
      return "Queued";
    }
  }
}
