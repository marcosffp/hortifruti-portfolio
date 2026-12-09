package com.hortifruti.sl.hortifruti.dto.purchase;

/**
 * Resultado da troca de cliente de uma compra avulsa.
 *
 * @param repricedItems itens cujo preço foi alterado pela tabela do novo cliente
 * @param newClientHasPriceTable se o novo cliente tem tabela de preços CONFIRMADA vigente na data
 *     da compra — quando {@code false}, todos os preços foram mantidos
 */
public record ChangePurchaseClientResponse(
    PurchaseResponse purchase, int repricedItems, boolean newClientHasPriceTable) {}
