package com.example.khel_club_master_BE.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "users")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false, length = 15)
    private String phone;

    @Column(length = 100)
    private String name;

    @Column(unique = true, length = 30)
    private String username;

    @Column(unique = true, length = 10)
    private String clubId;

    @Column(length = 50)
    private String avatarId;

    @Column(length = 500)
    private String photoUrl;

    @Builder.Default
    @Column(nullable = false)
    private long coins = 0;

    @Builder.Default
    @Column(nullable = false)
    private long points = 0;

    @Builder.Default
    @Column(nullable = false)
    private boolean profileCompleted = false;

    @Builder.Default
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column
    private Instant lastSeenAt;
}
