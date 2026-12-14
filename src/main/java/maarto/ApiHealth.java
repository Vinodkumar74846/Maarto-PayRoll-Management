package maarto;

import java.util.Map;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.Status;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ApiHealth {
  // Some proxies forward /api/* unchanged. Expose only the aggregate status.
  @GetMapping("/api/health")
  ResponseEntity<Map<String, String>> health() {
    var status = endpoint.health().getStatus();
    return ResponseEntity.status(Status.UP.equals(status) ? 200 : 503)
      .cacheControl(org.springframework.http.CacheControl.noStore())
      .body(Map.of("status", status.getCode()));
  }

  private final HealthEndpoint endpoint;

  ApiHealth(HealthEndpoint endpoint) {
    this.endpoint = endpoint;
  }
}
