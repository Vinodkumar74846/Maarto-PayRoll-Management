package maarto;

import static org.junit.jupiter.api.Assertions.*;

import java.time.*;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:push;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=postgres",
    "spring.datasource.password=",
    "app.key=integration-only-random-test-value-0000000",
    "app.demo-data.payroll=false",
    "APP_TIMEZONE=Asia/Kolkata",
    "FIREBASE_CREDENTIALS_FILE=",
    "app.push.auto-keys=true",
  }
)
@ActiveProfiles("dev")
@Transactional
class PushTest {

  @Autowired
  JdbcTemplate db;

  @Autowired
  PushApi api;

  @Autowired
  PushWorker worker;

  @Autowired PushNotifications browser;
  @Autowired BrowserKeys keys;

  @Test void preparesModernPushAndClassifiesResponses() throws Exception {
    var pair = keys.load();
    var push = new nl.martijndwars.webpush.PushService(pair[0],pair[1],"mailto:test@maarto.com");
    var generator = java.security.KeyPairGenerator.getInstance("EC","BC");
    generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
    var device = generator.generateKeyPair();
    var msg = new nl.martijndwars.webpush.Notification("https://fcm.googleapis.com/fcm/send/local-test",
      device.getPublic(),new byte[16],"{\"title\":\"Test\"}".getBytes(),120);
    var post = push.preparePost(msg,nl.martijndwars.webpush.Encoding.AES128GCM);
    assertEquals("aes128gcm",post.getFirstHeader("Content-Encoding").getValue());
    assertTrue(post.getFirstHeader("Authorization").getValue().startsWith("vapid "));
    assertEquals("Sent",PushNotifications.result(201).state());
    assertEquals("Queued",PushNotifications.result(429).state());
    assertEquals("Queued",PushNotifications.result(503).state());
    assertTrue(PushNotifications.result(410).reason().contains("expired"));
    assertTrue(PushNotifications.result(403).reason().contains("403"));
  }

  @Test void browserFallbackAndInbox() throws Exception {
    assertTrue(browser.available());
    assertArrayEquals(keys.load(), keys.load());
    long owner = employee();
    db.update("insert into push_subscriptions(account_id,endpoint,p256dh,auth) select account_id,?,?,? from employees where id=?",
      "https://web.push.apple.com/test","stub","stub",owner);
    long id = api.save(new PushApi.Draft(null,"Both channels","Test",Set.of(owner),null,null,0,1));
    worker.dispatch(id,System.currentTimeMillis());
    worker.dispatch(id,System.currentTimeMillis());
    assertEquals(1,db.queryForObject("select count(*) from push_delivery where browser_device is not null and employee_id=? and state='Queued'",Integer.class,owner));
    assertEquals(1,db.queryForObject("select count(*) from admin_announcement_recipients r join admin_announcements a on r.announcement_id=a.id where employee_id=? and title='Both channels'",Integer.class,owner));
  }

  @Test
  void messagingSdkInitializesOffline() {
    var credentials = com.google.auth.oauth2.GoogleCredentials.create(
      new com.google.auth.oauth2.AccessToken(
        "offline",
        new java.util.Date(System.currentTimeMillis() + 60000)
      )
    );
    var app = com.google.firebase.FirebaseApp.initializeApp(
      com.google.firebase.FirebaseOptions.builder()
        .setProjectId("demo-only")
        .setCredentials(credentials)
        .build(),
      "test-only"
    );
    try {
      assertNotNull(
        com.google.firebase.messaging.FirebaseMessaging.getInstance(app)
      );
    } finally {
      app.delete();
    }
  }

  long employee() {
    return db.queryForObject("select min(id) from employees", Long.class);
  }

  @Test
  void repeatAndHistory() {
    long id = api.save(
      new PushApi.Draft(
        null,
        "Test",
        "Body",
        Set.of(employee()),
        null,
        null,
        15,
        2
      )
    );
    long now = System.currentTimeMillis();
    api.change(id, "pause");
    worker.dispatch(id, now);
    assertTrue(api.history(id, 0).isEmpty());
    api.change(id, "resume");
    worker.dispatch(id, now);
    worker.dispatch(id, now);
    assertEquals(1, api.history(id, 0).size());
    worker.dispatch(id, now + 900000);
    worker.dispatch(id, now + 1800000);
    assertEquals(2, api.history(id, 0).size());
    assertEquals("Failed", api.history(id, 0).getFirst().get("state"));
    assertEquals("No registered device at send time.",api.history(id,0).getFirst().get("failure_reason"));
    assertNotNull(api.list(0).get("jobs"));
  }

  @Test
  void deviceFailureRetriesAndInvalidates() {
    var fcm = new FirebaseDelivery(
      new org.springframework.mock.env.MockEnvironment()
    ) {
      int attempts;
      @Override java.util.Map<String,String> config() { return java.util.Map.of("projectId","test"); }

      @Override
      String send(
        String token,
        long occurrence,
        String title,
        String body,
        boolean birthday,
        long ttl
      ) {
        return ++attempts == 1 ? "Queued" : "Invalid";
      }
    };
    var fake = new PushWorker(db, null, fcm, browser, "Asia/Kolkata");
    long owner = employee();
    db.update(
      "insert into fcm_device(employee_id,installation,token,refreshed) values(?,?,?,?)",
      owner,
      "browser",
      "offline",
      1
    );
    long id = api.save(
      new PushApi.Draft(null, "Test", "Body", Set.of(owner), null, null, 0, 1)
    );
    fake.dispatch(id, System.currentTimeMillis());
    long delivery = db.queryForObject(
      "select id from push_delivery where employee_id=? and device is not null",
      Long.class,
      owner
    );
    fake.deliver(delivery);
    fake.deliver(delivery);
    assertEquals(1, api.history(id, 0).getFirst().get("attempts"));
    db.update("update push_delivery set retry_at=0 where id=?", delivery);
    fake.deliver(delivery);
    assertEquals("Failed", api.history(id, 0).getFirst().get("state"));
    assertEquals(
      0,
      db.queryForObject(
        "select count(*) from fcm_device where token='offline'",
        Integer.class
      )
    );
  }

  @Test
  void birthdayOnlyOnceAndOnlyForOwner() {
    var today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    var owner = employee();
    var account = db.queryForObject(
      "select account_id from employees where id=?",
      Long.class,
      owner
    );
    var auth = new TestingAuthenticationToken(account.toString(), "");
    db.update("update employees set date_of_birth=null");
    assertEquals(false, api.celebration(auth).get("birthday"));
    db.update(
      "update employees set date_of_birth=? where id=?",
      today.minusYears(28),
      owner
    );
    assertEquals(true, api.celebration(auth).get("birthday"));
    for (int i = 0; i < 2; i++) worker.birthdays(
      today,
      System.currentTimeMillis()
    );
    assertEquals(
      1,
      db.queryForObject(
        "select count(*) from birthday_history where employee_id=?",
        Integer.class,
        owner
      )
    );
  }
}
