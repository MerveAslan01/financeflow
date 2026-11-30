package dev.financeflow;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface TransferRepository extends JpaRepository<Transfer, UUID> {
    Optional<Transfer> findByRequestKey(String key);

    List<Transfer> findBySourceIdOrDestinationIdOrderByCreatedAtDescIdDesc(
            UUID sourceId, UUID destinationId, Pageable pageable);
}
