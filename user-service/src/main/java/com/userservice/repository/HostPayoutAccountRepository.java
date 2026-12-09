package com.userservice.repository;

import com.userservice.entity.HostPayoutAccount;
import com.userservice.entity.HostPayoutAccountStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface HostPayoutAccountRepository extends JpaRepository<HostPayoutAccount, UUID> {
    List<HostPayoutAccount> findByHostIdOrderByCreatedAtDesc(UUID hostId);
    List<HostPayoutAccount> findByStatusOrderByCreatedAtAsc(HostPayoutAccountStatus status);
    Optional<HostPayoutAccount> findFirstByHostIdAndDefaultAccountTrueAndStatus(
            UUID hostId, HostPayoutAccountStatus status);
}
