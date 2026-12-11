package com.quickquery.portal;

import com.quickquery.portal.config.QuickQueryProperties;
import com.quickquery.portal.data.PortalRepository;
import java.util.Arrays;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.security.crypto.password.PasswordEncoder;

@SpringBootApplication
@EnableAsync
public class KnowledgeSharingBackendApplication {
  private static final Logger log = LoggerFactory.getLogger(KnowledgeSharingBackendApplication.class);

  public static void main(String[] args) {
    SpringApplication.run(KnowledgeSharingBackendApplication.class, args);
  }

  @Bean
  CommandLineRunner seedDemoData(PortalRepository repository, PasswordEncoder passwordEncoder, QuickQueryProperties properties) {
    return args -> {
      if (properties.shouldSeedDemoData()) {
        repository.seedDemoData(passwordEncoder);
      }
      List<String> adminEmails = properties.adminEmails() == null ? List.of()
          : Arrays.stream(properties.adminEmails().split(",")).map(String::trim).filter(e -> !e.isEmpty()).toList();
      if (!adminEmails.isEmpty()) {
        int promoted = repository.promoteToAdmin(adminEmails);
        log.info("ADMIN_EMAILS: promoted {} existing account(s) to admin", promoted);
      }
      if (properties.isProduction() && repository.demoAdminUsesDefaultPassword(passwordEncoder)) {
        log.error("SECURITY: the demo account admin@symposium.edu still has its public default password. "
            + "Change its password or delete it from the admin dashboard.");
      }
      int reset = repository.resetStaleSyllabi();
      if (reset > 0) {
        log.info("Reset {} syllabi stuck in 'processing' from a previous run", reset);
      }
    };
  }
}
