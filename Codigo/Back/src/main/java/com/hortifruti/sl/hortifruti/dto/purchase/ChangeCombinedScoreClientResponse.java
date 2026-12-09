package com.hortifruti.sl.hortifruti.dto.purchase;

import java.math.BigDecimal;

/**
 * Resultado da troca de cliente de um agrupamento.
 *
 * @param repricedItems itens das compras vinculadas cujo preço foi alterado pela tabela do novo
 *     cliente
 * @param purchasesWithoutPriceTable compras cuja data não tem tabela de preços CONFIRMADA vigente
 *     do novo cliente (preços mantidos)
 * @param newTotal valor total do agrupamento após a troca
 */
public record ChangeCombinedScoreClientResponse(
    String message,
    int transferredPurchases,
    int repricedItems,
    int purchasesWithoutPriceTable,
    BigDecimal newTotal) {}
