package io.github.mhnuk2007.finsim.registry.internal;

import io.github.mhnuk2007.finsim.registry.InstitutionStatus;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Internal: other modules must go through {@code Registry}. */
public interface InstitutionRepository extends JpaRepository<InstitutionEntity, String> {

  @Query(
      "SELECT DISTINCT i FROM InstitutionEntity i"
          + " LEFT JOIN FETCH i.capabilities"
          + " WHERE i.id IN :ids AND i.status = :status"
          + " ORDER BY i.id ASC")
  List<InstitutionEntity> findWithCapabilitiesByIdsAndStatus(
      @Param("ids") Collection<String> ids, @Param("status") InstitutionStatus status);
}
