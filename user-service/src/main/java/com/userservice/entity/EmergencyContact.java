package com.userservice.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "emergency_contacts", indexes = {
    @Index(name = "idx_emergency_contacts_user", columnList = "user_id")
})
@Getter
@Setter
@ToString
public class EmergencyContact {
  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID contactId;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "user_id", nullable = false)
  @ToString.Exclude
  private User user;

  @Column(nullable = false, length = 200)
  private String contactName;

  @Column(length = 50)
  private String relationship;

  @Column(nullable = false, length = 20)
  private String phoneNumber;

  @Column(length = 255)
  private String email;

  @CreationTimestamp
  private LocalDateTime createdAt;
}
