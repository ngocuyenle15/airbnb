package com.listingservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.FieldDefaults;

import java.time.LocalDateTime;

/** A host whose account an admin blocked: none of their listings may be public until unblocked. */
@Getter
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
@Entity
@Table(name = "blocked_hosts")
public class BlockedHost {

    @Id
    @Column(name = "host_id")
    String hostId;  // Keycloak user ID, same value as listings.host_id

    @Column(name = "blocked_at", nullable = false)
    LocalDateTime blockedAt;
}
