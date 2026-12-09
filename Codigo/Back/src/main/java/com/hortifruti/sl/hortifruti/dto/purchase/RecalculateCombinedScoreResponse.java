package com.hortifruti.sl.hortifruti.dto.purchase;

import java.math.BigDecimal;

/**
 * Resultado do recálculo de um agrupamento.
 *
 * @param addedPurchases compras do período que ainda não estavam vinculadas e foram incluídas
 * @param removedPurchases compras que não atendem mais aos critérios e foram desvinculadas (a
 *     compra em si continua no sistema)
 * @param totalPurchases compras vinculadas após o recálculo
 * @param purchasesInOtherGroupings compras do período que já pertencem a outro agrupamento e por
 *     isso não foram incluídas
 * @param previousTotal valor total antes do recálculo
 * @param newTotal valor total após o recálculo
 */
public record RecalculateCombinedScoreResponse(
    String message,
    int addedPurchases,
    int removedPurchases,
    int totalPurchases,
    int purchasesInOtherGroupings,
    BigDecimal previousTotal,
    BigDecimal newTotal) {}
