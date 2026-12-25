package maarto;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
class WebPages implements WebMvcConfigurer {
  // Only browser routes may fall back to the React shell. Never forward API requests.
  static final String[] PATHS = {
    "/", "/overview", "/employees", "/employees/{id:[0-9]+}", "/attendance", "/leave", "/payroll",
    "/notifications", "/push-notification-management", "/support", "/change-password",
    "/payslips", "/reports", "/settings", "/salary", "/profile", "/help", "/support-tickets"
  };

  @Override
  public void addViewControllers(ViewControllerRegistry registry) {
    for (String path : PATHS) registry.addViewController(path).setViewName("forward:/index.html");
  }
}
