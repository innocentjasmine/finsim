package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mhnuk2007.finsim.registry.Capability;
import io.github.mhnuk2007.finsim.registry.CreateNetwork;
import io.github.mhnuk2007.finsim.registry.InstitutionStatus;
import io.github.mhnuk2007.finsim.registry.InstitutionType;
import io.github.mhnuk2007.finsim.registry.NetworkDirectory;
import io.github.mhnuk2007.finsim.registry.RegisterInstitution;
import io.github.mhnuk2007.finsim.registry.Registry;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class RegistryDirectoryBatchIntegrationTests {

  @Container
  static final PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>("postgres:17-alpine")
          .withDatabaseName("finsim_registry_batch")
          .withUsername("finsim")
          .withPassword("finsim");

  @DynamicPropertySource
  static void registerProps(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add("spring.jpa.properties.hibernate.generate_statistics", () -> "true");
  }

  @Autowired private Registry registry;
  @Autowired private EntityManagerFactory entityManagerFactory;

  @Test
  @DisplayName(
      "Issue #377: batches directory reads, filters SUSPENDED, and preserves sorted capabilities")
  void batchesDirectoryReadsAndFiltersSuspended() {
    String netEmpty = "net-empty-" + UUID.randomUUID().toString().substring(0, 8);
    registry.createNetwork(new CreateNetwork(netEmpty, "Empty Net", Set.of("USD")));

    Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    stats.clear();
    NetworkDirectory emptyDir = registry.directory(netEmpty);
    assertThat(emptyDir.participants()).isEmpty();
    long emptyQueries = stats.getPrepareStatementCount();

    String netBig = "net-big-" + UUID.randomUUID().toString().substring(0, 8);
    registry.createNetwork(new CreateNetwork(netBig, "Batch Net", Set.of("USD")));

    String prefix = "b" + UUID.randomUUID().toString().substring(0, 6);
    for (int i = 19; i >= 0; i--) {
      String id = "%s-%02d".formatted(prefix, i);
      registry.register(
          new RegisterInstitution(
              id,
              "Bank " + i,
              InstitutionType.BANK,
              "http://localhost:" + (19000 + i),
              Set.of(
                  Capability.ACCOUNT_DEBIT, Capability.ACCOUNT_CREDIT, Capability.STATUS_QUERY)));
      registry.addMember(netBig, id);
      if (i % 5 == 0) {
        registry.updateStatus(id, InstitutionStatus.SUSPENDED);
      }
    }

    stats.clear();
    NetworkDirectory dir = registry.directory(netBig);
    long batchQueries = stats.getPrepareStatementCount();

    List<String> returnedIds =
        dir.participants().stream().map(NetworkDirectory.ParticipantDirectoryEntry::id).toList();
    assertThat(returnedIds).hasSize(16);
    assertThat(returnedIds).isSorted().doesNotHaveDuplicates();
    assertThat(returnedIds)
        .noneMatch(
            id ->
                id.endsWith("-00")
                    || id.endsWith("-05")
                    || id.endsWith("-10")
                    || id.endsWith("-15"));
    assertThat(dir.participants())
        .allSatisfy(
            p ->
                assertThat(p.capabilities())
                    .containsExactlyInAnyOrder(
                        Capability.ACCOUNT_DEBIT,
                        Capability.ACCOUNT_CREDIT,
                        Capability.STATUS_QUERY));
    // Bounded statement count: network lookup + member IDs + single batched institution+capability
    // fetch.
    assertThat(batchQueries).isLessThanOrEqualTo(emptyQueries + 2);
  }
}
