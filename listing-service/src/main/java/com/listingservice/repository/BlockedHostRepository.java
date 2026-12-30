package com.listingservice.repository;

import com.listingservice.entity.BlockedHost;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BlockedHostRepository extends JpaRepository<BlockedHost, String> {
}
