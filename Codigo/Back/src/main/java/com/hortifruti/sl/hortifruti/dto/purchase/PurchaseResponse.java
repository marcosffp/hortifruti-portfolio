package com.hortifruti.sl.hortifruti.dto.purchase;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * {@code combinedScoreId} é {@code null} para compra avulsa — o front usa isso para decidir se o
 * cliente pode ser trocado direto na compra ou só pelo agrupamento.
 */
public record PurchaseResponse(
    Long id,
    LocalDateTime purchaseDate,
    BigDecimal total,
    LocalDateTime updatedAt,
    Long combinedScoreId) {}
