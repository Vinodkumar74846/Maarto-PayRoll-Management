package maarto;

import static org.junit.jupiter.api.Assertions.*;

import nl.martijndwars.webpush.PushService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class WebPushTest {

  @Test
  void acceptsOnlyHttpsPushProviderEndpoints() {
    assertDoesNotThrow(() ->
      PushNotifications.validateEndpoint("https://fcm.googleapis.com/fcm/send/subscription-token")
    );
    assertThrows(ResponseStatusException.class, () ->
      PushNotifications.validateEndpoint("http://fcm.googleapis.com/fcm/send/subscription-token")
    );
    assertThrows(ResponseStatusException.class, () ->
      PushNotifications.validateEndpoint("https://127.0.0.1/admin")
    );
    assertThrows(ResponseStatusException.class, () ->
      PushNotifications.validateEndpoint("https://fcm.googleapis.com.attacker.example/subscription")
    );
  }

  @Test
  void initializesPushServiceFromVapidKeysWithoutSendingNetworkTraffic() {
    PushNotifications.ensureCryptoProvider();
    assertDoesNotThrow(() ->
      new PushService(
        "BGgL7I82SAQM78oyGwaJdrQFhVfZqL9h4Y18BLtgJQ-9pSGXwxqAWQudqmcv41RcWgk1ssUeItv4-8khxbhYveM=",
        "ANlfcVVFB4JiMYcI74_h9h04QZ1Ks96AyEa1yrMgDwn3",
        "mailto:test@maarto.com"
      )
    );
  }
}
