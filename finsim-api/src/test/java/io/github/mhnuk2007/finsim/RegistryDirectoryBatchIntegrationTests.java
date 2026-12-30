package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mhnuk2007.finsim.registry.Capability;
import io.github.mhnuk2007.finsim.registry.CreateNetwork;
import io.github.mhnuk2007.finsim.registry.InstitutionStatus;
import io.github.mhnuk2007.finsim.registry.InstitutionType;
import io.github.mhnuk2007.finsim.registry.NetworkDirectory;
import io.github.mhnuk2007.finsim.registry.RegisterInstitution;
import io.github.mhnuk2007.finsim.registry.Registry;
import jakarta.persistence.EntityManagerFactory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
      "Issue #377: batches 505 members across batch boundary, filters SUSPENDED, keeps Java sort order and heterogeneous capabilities")
  void batchesDirectoryReadsAcrossBatchBoundary() {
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
    int totalMembers = 505;
    List<String> expectedActiveIds = new ArrayList<>();
    Map<String, Set<Capability>> expectedCapsById = new HashMap<>();

    for (int i = totalMembers - 1; i >= 0; i--) {
      String id = (i % 2 == 0) ? "%s-%03d".formatted(prefix, i) : "%s-z%03d".formatted(prefix, i);
      Set<Capability> caps =
          switch (i % 3) {
            case 0 -> Set.of(Capability.ACCOUNT_DEBIT, Capability.STATUS_QUERY);
            case 1 -> Set.of(Capability.ACCOUNT_CREDIT);
            default ->
                Set.of(
                    Capability.ACCOUNT_DEBIT, Capability.ACCOUNT_CREDIT, Capability.STATUS_QUERY);
          };
      registry.register(
          new RegisterInstitution(
              id, "Bank " + i, InstitutionType.BANK, "http://localhost:" + (19000 + i), caps));
      registry.addMember(netBig, id);
      if (i == 0 || i == 100 || i == 499 || i == 502) {
        registry.updateStatus(id, InstitutionStatus.SUSPENDED);
      } else {
        expectedActiveIds.add(id);
        expectedCapsById.put(id, caps);
      }
    }
    expectedActiveIds.sort(String::compareTo);

    stats.clear();
    NetworkDirectory dir = registry.directory(netBig);
    long batchQueries = stats.getPrepareStatementCount();

    List<String> returnedIds =
        dir.participants().stream().map(NetworkDirectory.ParticipantDirectoryEntry::id).toList();
    assertThat(returnedIds).containsExactlyElementsOf(expectedActiveIds);
    assertThat(returnedIds).doesNotHaveDuplicates();
    assertThat(dir.participants())
        .allSatisfy(
            p ->
                assertThat(p.capabilities())
                    .containsExactlyInAnyOrderElementsOf(expectedCapsById.get(p.id())));
    // Unmodifiable result list matching original .toList() contract.
    assertThatThrownBy(() -> dir.participants().clear())
        .isInstanceOf(UnsupportedOperationException.class);
    // 505 members = 2 batches (500 + 5), so at most 2 extra institution queries beyond empty dir.
    assertThat(batchQueries).isLessThanOrEqualTo(emptyQueries + 3);
  }
}
