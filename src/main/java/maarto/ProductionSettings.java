package maarto;

import java.net.URI;
import java.util.Map;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

final class ProductionSettings {
  private ProductionSettings() {}

  static void configure(ConfigurableEnvironment env) {
    if (!env.matchesProfiles("prod")) return;
    String raw = env.getProperty("spring.datasource.url");
    if (blank(raw)) raw = env.getProperty("DB_URL");
    if (blank(raw)) raw = env.getProperty("DATABASE_URL");
    if (blank(raw)) throw new IllegalStateException("Set DATABASE_URL or DB_URL to the PostgreSQL connection URL.");

    URI db = parse(raw.strip().replaceFirst("^jdbc:", ""), "database URL");
    if (!("postgresql".equals(db.getScheme()) || "postgres".equals(db.getScheme())) ||
        db.getRawPath().length() < 2 || db.getRawPath().substring(1).contains("/") ||
        db.getPort() == 0 || db.getPort() > 65535) {
      throw new IllegalStateException("Expected postgresql://host:port/database or its JDBC form.");
    }
    String[] credentials = db.getUserInfo() == null ? new String[0] : db.getUserInfo().split(":", 2);
    String user = env.getProperty("spring.datasource.username", env.getProperty("DB_USER"));
    String password = env.getProperty("spring.datasource.password", env.getProperty("DB_PASSWORD"));
    if (blank(user) && credentials.length > 0) user = credentials[0];
    if (blank(password) && credentials.length > 1) password = credentials[1];
    if (blank(user) || blank(password))
      throw new IllegalStateException("Set DB_USER and DB_PASSWORD or supply credentials in DATABASE_URL.");

    String origin = env.getProperty("RENDER_EXTERNAL_URL");
    if (blank(origin)) origin = env.getProperty("APP_ORIGIN");
    URI site = parse(origin, "APP_ORIGIN");
    if (!("https".equals(site.getScheme()) || "http".equals(site.getScheme())) ||
        site.getUserInfo() != null || site.getQuery() != null || !site.getPath().isEmpty())
      throw new IllegalStateException("APP_ORIGIN must be the frontend origin without a path or trailing slash.");
    String secret = env.getProperty("JWT_SECRET");
    if (blank(secret) || secret.length() < 32)
      throw new IllegalStateException("JWT_SECRET must have at least 32 characters.");

    String jdbc = "jdbc:postgresql://" + db.getHost() + (db.getPort() < 0 ? "" : ":" + db.getPort())
      + db.getRawPath() + (db.getRawQuery() == null ? "" : "?" + db.getRawQuery());
    env.getPropertySources().addFirst(new MapPropertySource("validatedProductionSettings", Map.of(
      "app.origin", origin,
      "spring.datasource.url", jdbc,
      "spring.datasource.username", user,
      "spring.datasource.password", password
    )));
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }

  private static URI parse(String value, String name) {
    try {
      URI uri = URI.create(value == null ? "" : value);
      if (uri.getHost() != null && uri.getFragment() == null) return uri;
    } catch (IllegalArgumentException ignored) {
      // A URI parsing exception may contain credentials. Never log the input.
    }
    throw new IllegalStateException("Missing or invalid " + name + ". Check the deployment environment.");
  }
}
