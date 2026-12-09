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
 * Registro de rastreabilidade de cada troca de cliente de uma compra avulsa (sem agrupamento) — ver
 * {@code PurchaseClientChangeService}. Gravado na mesma transação da troca.
 */
@Entity
@Table(name = "purchase_client_change_log")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PurchaseClientChangeLog {

  private static final ZoneId BRAZIL_ZONE = ZoneId.of("America/Sao_Paulo");

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "purchase_id", nullable = false)
  private Long purchaseId;

  @Column(name = "previous_client_id", nullable = false)
  private Long previousClientId;

  @Column(name = "new_client_id", nullable = false)
  private Long newClientId;

  /** Itens cujo preço foi reajustado pela tabela de preços do novo cliente. */
  @Column(name = "repriced_items", nullable = false)
  private int repricedItems;

  @Column(name = "previous_total", precision = 15, scale = 2)
  private BigDecimal previousTotal;

  @Column(name = "new_total", precision = 15, scale = 2)
  private BigDecimal newTotal;

  @Column(name = "changed_by_user_id")
  private Long changedByUserId;

  @Column(name = "changed_by_username")
  private String changedByUsername;

  @Column(name = "changed_at", nullable = false)
  private LocalDateTime changedAt;

  @PrePersist
  protected void onCreate() {
    this.changedAt = LocalDateTime.now(BRAZIL_ZONE);
  }
}
