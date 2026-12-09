package com.hortifruti.sl.hortifruti.model.purchase;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Registro de rastreabilidade de cada recálculo de um {@link CombinedScore} (ver {@code
 * CombinedScoreRecalculationService}): quem recalculou, quando, com qual período, quais compras
 * entraram/saíram e o total antes/depois. Gravado na mesma transação do recálculo — se ele falhar,
 * o registro também não existe.
 */
@Entity
@Table(name = "combined_score_recalculation_log")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CombinedScoreRecalculationLog {

  private static final ZoneId BRAZIL_ZONE = ZoneId.of("America/Sao_Paulo");

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "combined_score_id", nullable = false)
  private Long combinedScoreId;

  @Column(name = "period_start", nullable = false)
  private LocalDateTime periodStart;

  @Column(name = "period_end", nullable = false)
  private LocalDateTime periodEnd;

  /** IDs das compras vinculadas neste recálculo, separados por vírgula (vazio se nenhuma). */
  @Column(name = "added_purchase_ids", columnDefinition = "TEXT")
  private String addedPurchaseIds;

  /** IDs das compras desvinculadas neste recálculo, separados por vírgula (vazio se nenhuma). */
  @Column(name = "removed_purchase_ids", columnDefinition = "TEXT")
  private String removedPurchaseIds;

  /** Quantidade de compras vinculadas ao agrupamento após o recálculo. */
  @Column(name = "total_purchases", nullable = false)
  private int totalPurchases;

  @Column(name = "previous_total", precision = 15, scale = 2)
  private BigDecimal previousTotal;

  @Column(name = "new_total", precision = 15, scale = 2)
  private BigDecimal newTotal;

  @Column(name = "recalculated_by_user_id")
  private Long recalculatedByUserId;

  @Column(name = "recalculated_by_username")
  private String recalculatedByUsername;

  @Column(name = "recalculated_at", nullable = false)
  private LocalDateTime recalculatedAt;

  @PrePersist
  protected void onCreate() {
    this.recalculatedAt = LocalDateTime.now(BRAZIL_ZONE);
  }
}
