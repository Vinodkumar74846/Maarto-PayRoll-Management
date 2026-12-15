package maarto;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class ProductionSettingsTest {
  private MockEnvironment production() {
    var env = new MockEnvironment();
    env.setDefaultProfiles("prod");
    return env.withProperty("APP_ORIGIN", "https://example.org")
      .withProperty("JWT_SECRET", "x".repeat(32));
  }

  @Test
  void acceptsRenderUrlsAndKeepsCredentialsOutOfJdbcUrl() {
    for (String key : new String[]{"DATABASE_URL", "DB_URL", "spring.datasource.url"}) {
      var env = production().withProperty(key, "postgresql://user:p%40ss%3Aword@db:5432/pay?sslmode=require");
      ProductionSettings.configure(env);
      assertEquals("jdbc:postgresql://db:5432/pay?sslmode=require", env.getProperty("spring.datasource.url"));
      assertEquals("user", env.getProperty("spring.datasource.username"));
      assertEquals("p@ss:word", env.getProperty("spring.datasource.password"));
    }
  }

  @Test
  void renderUsesItsOwnAddressEvenWithAnOldFrontendSetting() {
    var env = production().withProperty("DATABASE_URL", "postgresql://a:b@db/pay")
      .withProperty("RENDER_EXTERNAL_URL", "https://pay.example.org");
    ProductionSettings.configure(env);
    assertEquals("https://pay.example.org", env.getProperty("app.origin"));
  }

  @Test
  void preservesJdbcAndExplicitCredentials() {
    var env = production().withProperty("DB_URL", "jdbc:postgresql://db/pay")
      .withProperty("DB_USER", "admin").withProperty("DB_PASSWORD", "test");
    ProductionSettings.configure(env);
    assertEquals("jdbc:postgresql://db/pay", env.getProperty("spring.datasource.url"));
    assertEquals("admin", env.getProperty("spring.datasource.username"));
  }

  @Test
  void rejectsBadSettingsWithoutPrintingSecrets() {
    for (String bad : new String[]{"", "https://user:hidden@db/pay", "postgres://user:hidden@db/", "hidden value"}) {
      var env = production().withProperty("DATABASE_URL", bad);
      var error = assertThrows(IllegalStateException.class, () -> ProductionSettings.configure(env));
      assertFalse(error.getMessage().contains("hidden"));
      assertNull(error.getCause());
    }
    for (String key : new String[]{"APP_ORIGIN", "JWT_SECRET", "DB_USER", "DB_PASSWORD"}) {
      var env = production().withProperty("DB_URL", "postgres://db/pay")
        .withProperty("DB_USER", "admin").withProperty("DB_PASSWORD", "test").withProperty(key, "");
      assertThrows(IllegalStateException.class, () -> ProductionSettings.configure(env));
    }
  }

  @Test
  void leavesDevelopmentAlone() {
    var env = production();
    env.setActiveProfiles("dev");
    ProductionSettings.configure(env);
    assertNull(env.getProperty("spring.datasource.url"));
  }
}
