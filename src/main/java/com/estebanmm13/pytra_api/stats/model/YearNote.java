package com.estebanmm13.pytra_api.stats.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
@Entity
@Builder
@Table(name = "year_notes")
public class YearNote {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private Integer year;

    @Column(columnDefinition = "TEXT")
    private String summary;

    @Column(columnDefinition = "TEXT")
    private String highlights;

    /**
     * The GOTY picked among the games tied on the year's best average; only honoured while that game is
     * still one of them (else the automatic pick stands). Null: never picked.
     */
    private Long gotyGameId;

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt;
}
